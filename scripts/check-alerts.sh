#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
command -v jq >/dev/null || { printf 'jq is required.\n' >&2; exit 1; }
command -v node >/dev/null || { printf 'Node.js is required for the fake Telegram server.\n' >&2; exit 1; }
capture_file=$(mktemp)
port_file=$(mktemp)
response_file=$(mktemp)
chmod 600 "$capture_file" "$port_file" "$response_file"
original_bot_token_set=${TELEGRAM_BOT_TOKEN+x}
original_bot_token=${TELEGRAM_BOT_TOKEN:-}
original_api_base_set=${TELEGRAM_API_BASE_URL+x}
original_api_base=${TELEGRAM_API_BASE_URL:-}
cleanup() {
  if [[ -n "$original_bot_token_set" ]]; then export TELEGRAM_BOT_TOKEN="$original_bot_token"; else unset TELEGRAM_BOT_TOKEN; fi
  if [[ -n "$original_api_base_set" ]]; then export TELEGRAM_API_BASE_URL="$original_api_base"; else unset TELEGRAM_API_BASE_URL; fi
  docker compose --profile app up -d --no-deps --force-recreate worker >/dev/null 2>&1 || true
  kill "${fake_pid:-}" 2>/dev/null || true
  rm -f "$capture_file" "$port_file" "$response_file"
}
trap cleanup EXIT
node scripts/fake-telegram.mjs "$capture_file" "$port_file" &
fake_pid=$!
for attempt in $(seq 1 30); do
  [[ -s "$port_file" ]] && break
  kill -0 "$fake_pid" 2>/dev/null || { printf 'Fake Telegram server failed.\n' >&2; exit 1; }
  sleep 1
done
[[ -s "$port_file" ]] || { printf 'Fake Telegram server did not start.\n' >&2; exit 1; }
fake_port=$(cat "$port_file")
export TELEGRAM_BOT_TOKEN=test-token
export TELEGRAM_API_BASE_URL="http://host.docker.internal:$fake_port"
bash scripts/check-backend.sh
docker compose --profile app up -d --no-deps --force-recreate ingest worker
query_address=$(docker compose --profile app port backend 8080)
ingest_address=$(docker compose --profile app port ingest 8080)
query_url="http://127.0.0.1:${query_address##*:}/api/v1"
ingest_url="http://127.0.0.1:${ingest_address##*:}/api/v1"
ready=false
for attempt in $(seq 1 90); do
  if curl --fail --silent --max-time 3 "http://127.0.0.1:${ingest_address##*:}/actuator/health/readiness" | grep -q '"status":"UP"'; then ready=true; break; fi
  sleep 2
done
[[ "$ready" == true ]] || { docker compose --profile app logs --tail=100 ingest >&2; exit 1; }
ready=false
for attempt in $(seq 1 90); do
  worker_logs=$(docker compose --profile app logs --no-color --tail=100 worker 2>/dev/null)
  if [[ "$worker_logs" == *'Started KestrelApplication'* ]]; then ready=true; break; fi
  if [[ "$worker_logs" == *'Application run failed'* ]]; then break; fi
  sleep 2
done
[[ "$ready" == true ]] || { docker compose --profile app logs --tail=100 worker >&2; exit 1; }
request() { curl --silent --show-error --output "$response_file" --write-out '%{http_code}' "$@"; }
expect() { if [[ "$1" != "$2" ]]; then printf 'Expected HTTP %s, got %s: ' "$2" "$1" >&2; cat "$response_file" >&2; exit 1; fi; }

test_id="$(date +%s)-$$"
registration=$(jq -nc --arg email "alerts-$test_id@example.test" --arg slug "alerts-$test_id" \
  '{email:$email,password:"Test-only-password-123456",displayName:"Alert Test",organizationName:"Alert Org",organizationSlug:$slug}')
status=$(request --header 'Content-Type: application/json' --data "$registration" "$query_url/auth/register")
expect "$status" 201
org_id=$(jq -er '.data.organizationId' "$response_file")
token=$(jq -er '.data.accessToken' "$response_file")
status=$(request --header "Authorization: Bearer $token" --header 'Content-Type: application/json' \
  --data '{"slug":"checkout","name":"Checkout"}' "$query_url/organizations/$org_id/projects")
expect "$status" 201
project_id=$(jq -er '.data.id' "$response_file")
status=$(request --header "Authorization: Bearer $token" --header 'Content-Type: application/json' \
  --data '{"name":"Alert Test SDK"}' "$query_url/projects/$project_id/keys")
expect "$status" 201
key=$(jq -er '.data.key' "$response_file")
chat_id="$(date +%s)$$"
rule=$(jq -nc --arg chat "$chat_id" '{name:"Checkout errors",threshold:1,windowMinutes:2,cooldownSeconds:300,telegramChatId:$chat,enabled:true}')
status=$(request --header "Authorization: Bearer $token" --header 'Content-Type: application/json' \
  --data "$rule" "$query_url/alerts/rules?projectId=$project_id")
expect "$status" 201
rule_id=$(jq -er '.data.id' "$response_file")
event_id=$(uuidgen | tr '[:upper:]' '[:lower:]')
timestamp=$(date -u +%Y-%m-%dT%H:%M:%SZ)
batch=$(jq -nc --arg id "$event_id" --arg timestamp "$timestamp" \
  '{events:[{id:$id,timestamp:$timestamp,environment:"production",service:"checkout-api",exception:{type:"AlertTestError",message:"Checkout failed",frames:[]}}]}')
status=$(request --header 'Content-Type: application/json' --header "Authorization: Kestrel $key" --data "$batch" "$ingest_url/ingest/events")
expect "$status" 202
delivered=false
for attempt in $(seq 1 75); do
  status=$(request --get --header "Authorization: Bearer $token" --data-urlencode "projectId=$project_id" "$query_url/alerts/history")
  expect "$status" 200
  if jq -e --arg rule "$rule_id" 'any(.data[]; .ruleId == $rule and .deliveryStatus == "SENT")' "$response_file" >/dev/null \
      && jq -se --arg chat "$chat_id" 'any(.[]; .chat_id == $chat)' "$capture_file" >/dev/null; then delivered=true; break; fi
  sleep 2
done
[[ "$delivered" == true ]] || { docker compose --profile app logs --tail=100 worker >&2; printf 'Telegram alert was not delivered.\n' >&2; exit 1; }
alert_id=$(jq -er --arg rule "$rule_id" '.data[] | select(.ruleId == $rule) | .id' "$response_file")
status=$(request --header "Authorization: Bearer $token" --request POST "$query_url/alerts/history/$alert_id/acknowledge?projectId=$project_id")
expect "$status" 200
jq -e '.data.status == "ACKNOWLEDGED" and .data.acknowledgedAt != null' "$response_file" >/dev/null
sleep 35
status=$(request --get --header "Authorization: Bearer $token" --data-urlencode "projectId=$project_id" "$query_url/alerts/history")
expect "$status" 200
jq -e --arg rule "$rule_id" '[.data[] | select(.ruleId == $rule)] | length == 1' "$response_file" >/dev/null
paused=$(jq -c '.enabled=false' <<< "$rule")
status=$(request --header "Authorization: Bearer $token" --header 'Content-Type: application/json' \
  --data "$paused" --request PATCH "$query_url/alerts/rules/$rule_id?projectId=$project_id")
expect "$status" 200
jq -e '.data.enabled == false' "$response_file" >/dev/null
outsider=$(jq -nc --arg email "alerts-outsider-$test_id@example.test" --arg slug "alerts-outsider-$test_id" \
  '{email:$email,password:"Test-only-password-123456",displayName:"Outsider",organizationName:"Other Org",organizationSlug:$slug}')
status=$(request --header 'Content-Type: application/json' --data "$outsider" "$query_url/auth/register")
expect "$status" 201
outsider_token=$(jq -er '.data.accessToken' "$response_file")
status=$(request --get --header "Authorization: Bearer $outsider_token" --data-urlencode "projectId=$project_id" "$query_url/alerts/history")
expect "$status" 403
printf 'Alert checks passed: threshold evaluation, Telegram delivery, cooldown, acknowledgement, rule update, tenant isolation.\n'
