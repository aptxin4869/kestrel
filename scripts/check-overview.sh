#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
command -v jq >/dev/null || { printf 'jq is required.\n' >&2; exit 1; }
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
response_file=$(mktemp)
chmod 600 "$response_file"
trap 'rm -f "$response_file"' EXIT
request() { curl --silent --show-error --output "$response_file" --write-out '%{http_code}' "$@"; }
expect() { if [[ "$1" != "$2" ]]; then printf 'Expected HTTP %s, got %s: ' "$2" "$1" >&2; cat "$response_file" >&2; exit 1; fi; }

test_id="$(date +%s)-$$"
registration=$(jq -nc --arg email "overview-$test_id@example.test" --arg slug "overview-$test_id" \
  '{email:$email,password:"Test-only-password-123456",displayName:"Overview Test",organizationName:"Overview Org",organizationSlug:$slug}')
status=$(request --header 'Content-Type: application/json' --data "$registration" "$query_url/auth/register")
expect "$status" 201
org_id=$(jq -er '.data.organizationId' "$response_file")
token=$(jq -er '.data.accessToken' "$response_file")
status=$(request --header "Authorization: Bearer $token" --header 'Content-Type: application/json' \
  --data '{"slug":"checkout","name":"Checkout"}' "$query_url/organizations/$org_id/projects")
expect "$status" 201
project_id=$(jq -er '.data.id' "$response_file")
status=$(request --header "Authorization: Bearer $token" --header 'Content-Type: application/json' \
  --data '{"name":"Overview Test SDK"}' "$query_url/projects/$project_id/keys")
expect "$status" 201
key=$(jq -er '.data.key' "$response_file")
timestamp=$(date -u +%Y-%m-%dT%H:%M:%SZ)
log_id=$(uuidgen | tr '[:upper:]' '[:lower:]')
error_id=$(uuidgen | tr '[:upper:]' '[:lower:]')
log_batch=$(jq -nc --arg id "$log_id" --arg timestamp "$timestamp" \
  '{events:[{id:$id,timestamp:$timestamp,environment:"production",service:"checkout-api",level:"ERROR",message:"Overview test log"}]}')
error_batch=$(jq -nc --arg id "$error_id" --arg timestamp "$timestamp" \
  '{events:[{id:$id,timestamp:$timestamp,environment:"production",service:"checkout-api",userId:"customer-42",exception:{type:"OverviewError",message:"Checkout failed",frames:[{file:"checkout.ts",function:"run",line:10,inApp:true}]}}]}')
status=$(request --header 'Content-Type: application/json' --header "Authorization: Kestrel $key" --data "$log_batch" "$ingest_url/ingest/logs")
expect "$status" 202
status=$(request --header 'Content-Type: application/json' --header "Authorization: Kestrel $key" --data "$error_batch" "$ingest_url/ingest/events")
expect "$status" 202
found=false
for attempt in $(seq 1 60); do
  status=$(request --get --header "Authorization: Bearer $token" --data-urlencode "projectId=$project_id" \
    --data-urlencode 'environment=production' --data-urlencode 'service=checkout-api' "$query_url/overview")
  expect "$status" 200
  if jq -e '.data.metrics.logEvents == 1 and .data.metrics.errorEvents == 1 and .data.metrics.affectedUsers == 1 and .data.issues.unresolved == 1 and (.data.trend | length > 0) and (.data.recentIssues | length == 1)' "$response_file" >/dev/null; then found=true; break; fi
  sleep 2
done
[[ "$found" == true ]] || { docker compose --profile app logs --tail=100 worker >&2; printf 'Overview metrics did not become queryable.\n' >&2; exit 1; }
status=$(request --get --header "Authorization: Bearer $token" --data-urlencode "projectId=$project_id" \
  --data-urlencode 'environment=staging' "$query_url/overview")
expect "$status" 200
jq -e '.data.metrics.logEvents == 0 and .data.metrics.errorEvents == 0 and .data.issues.unresolved == 0' "$response_file" >/dev/null
status=$(request --get --header "Authorization: Bearer $token" --data-urlencode "projectId=$project_id" \
  --data-urlencode 'service=invalid service' "$query_url/overview")
expect "$status" 400
outsider=$(jq -nc --arg email "overview-outsider-$test_id@example.test" --arg slug "overview-outsider-$test_id" \
  '{email:$email,password:"Test-only-password-123456",displayName:"Outsider",organizationName:"Other Org",organizationSlug:$slug}')
status=$(request --header 'Content-Type: application/json' --data "$outsider" "$query_url/auth/register")
expect "$status" 201
outsider_token=$(jq -er '.data.accessToken' "$response_file")
status=$(request --get --header "Authorization: Bearer $outsider_token" --data-urlencode "projectId=$project_id" "$query_url/overview")
expect "$status" 403
printf 'Overview checks passed: real log and error counts, affected users, issues, trend, filters, and tenant isolation.\n'
