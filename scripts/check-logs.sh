#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
command -v jq >/dev/null || { printf 'jq is required for this check.\n' >&2; exit 1; }

bash scripts/check-backend.sh
docker compose --profile app up -d --no-deps --force-recreate ingest worker
query_address=$(docker compose --profile app port backend 8080)
ingest_address=$(docker compose --profile app port ingest 8080)
query_url="http://127.0.0.1:${query_address##*:}/api/v1"
ingest_url="http://127.0.0.1:${ingest_address##*:}/api/v1"
ingest_ready=false
for attempt in $(seq 1 90); do
  if curl --fail --silent --max-time 3 "http://127.0.0.1:${ingest_address##*:}/actuator/health/readiness" \
    | grep -q '"status":"UP"'; then ingest_ready=true; break; fi
  sleep 2
done
if [[ "$ingest_ready" != true ]]; then
  docker compose --profile app logs --tail=100 ingest >&2
  printf 'Ingestion API did not become ready.\n' >&2
  exit 1
fi
worker_ready=false
for attempt in $(seq 1 90); do
  worker_logs=$(docker compose --profile app logs --no-color --tail=100 worker 2>/dev/null)
  if [[ "$worker_logs" == *'Started KestrelApplication'* ]]; then worker_ready=true; break; fi
  if [[ "$worker_logs" == *'Application run failed'* ]]; then break; fi
  sleep 2
done
if [[ "$worker_ready" != true ]]; then
  docker compose --profile app logs --tail=100 worker >&2
  printf 'Log worker did not become ready.\n' >&2
  exit 1
fi
response_file=$(mktemp)
chmod 600 "$response_file"
trap 'rm -f "$response_file"' EXIT

request() {
  curl --silent --show-error --output "$response_file" --write-out '%{http_code}' "$@"
}

expect_status() {
  if [[ "$1" != "$2" ]]; then
    printf 'Expected HTTP %s, received %s: ' "$2" "$1" >&2
    jq -c '{error: .error, requestId: .requestId}' "$response_file" >&2 || cat "$response_file" >&2
    exit 1
  fi
}

test_id="$(date +%s)-$$"
registration=$(jq -nc --arg email "logs-$test_id@example.test" --arg slug "logs-$test_id" \
  '{email:$email,password:"Test-only-password-123456",displayName:"Log Test",organizationName:"Log Test Org",organizationSlug:$slug}')
status=$(request --header 'Content-Type: application/json' --data "$registration" "$query_url/auth/register")
expect_status "$status" 201
organization_id=$(jq -er '.data.organizationId' "$response_file")
access_token=$(jq -er '.data.accessToken' "$response_file")

status=$(request --header "Authorization: Bearer $access_token" --header 'Content-Type: application/json' \
  --data '{"slug":"checkout","name":"Checkout"}' "$query_url/organizations/$organization_id/projects")
expect_status "$status" 201
project_id=$(jq -er '.data.id' "$response_file")

status=$(request --header "Authorization: Bearer $access_token" --header 'Content-Type: application/json' \
  --data '{"name":"Log Test SDK"}' "$query_url/projects/$project_id/keys")
expect_status "$status" 201
project_key=$(jq -er '.data.key' "$response_file")

event_id=$(uuidgen | tr '[:upper:]' '[:lower:]')
timestamp=$(date -u +%Y-%m-%dT%H:%M:%SZ)
batch=$(jq -nc --arg id "$event_id" --arg timestamp "$timestamp" \
  '{events:[{id:$id,timestamp:$timestamp,environment:"production",service:"checkout-api",level:"ERROR",
    message:"Authorization: Bearer abc123 password=private-test",traceId:"4bf92f3577b34da6a3ce929d0e0e4736",
    attributes:{http_status:504,nested:{token:"private-test",request_id:"req-1"}},resource:{service_version:"1.0.0"}}]}')

status=$(request --header 'Content-Type: application/json' --header 'Authorization: Kestrel invalid' \
  --data "$batch" "$ingest_url/ingest/logs")
expect_status "$status" 401
status=$(request --header 'Content-Type: application/json' --header "Authorization: Kestrel $project_key" \
  --data "$batch" "$ingest_url/ingest/logs")
expect_status "$status" 202
jq -e '.data.accepted == 1 and .data.rejected == 0' "$response_file" >/dev/null

found=false
for attempt in $(seq 1 60); do
  status=$(request --get --header "Authorization: Bearer $access_token" \
    --data-urlencode "projectId=$project_id" --data-urlencode 'environment=production' \
    --data-urlencode 'service=checkout-api' "$query_url/logs")
  expect_status "$status" 200
  if jq -e --arg id "$event_id" 'any(.data[]; .id == $id)' "$response_file" >/dev/null; then found=true; break; fi
  sleep 2
done
if [[ "$found" != true ]]; then
  docker compose --profile app logs --tail=100 worker >&2
  printf 'Accepted log did not become queryable.\n' >&2
  exit 1
fi
jq -e --arg id "$event_id" '.data[] | select(.id == $id) | (.message | contains("abc123") | not)' "$response_file" >/dev/null
jq -e --arg id "$event_id" '.data[] | select(.id == $id) | (.attributes.nested | has("token") | not)' "$response_file" >/dev/null

status=$(request --get --header "Authorization: Bearer $access_token" \
  --data-urlencode "projectId=$project_id" "$query_url/logs/$event_id")
expect_status "$status" 200
jq -e --arg id "$event_id" '.data.id == $id and .data.attributes.http_status == 504' "$response_file" >/dev/null

status=$(request --header 'Content-Type: application/json' --header "Authorization: Kestrel $project_key" \
  --data "$batch" "$ingest_url/ingest/logs")
expect_status "$status" 202
for attempt in $(seq 1 30); do
  queued=$(docker compose --profile app exec -T redis sh -c \
    'redis-cli -a "$REDIS_PASSWORD" --no-auth-warning XLEN kestrel:logs:v1')
  if [[ "$queued" == "0" ]]; then break; fi
  sleep 2
done
status=$(request --get --header "Authorization: Bearer $access_token" \
  --data-urlencode "projectId=$project_id" "$query_url/logs")
expect_status "$status" 200
jq -e --arg id "$event_id" '[.data[] | select(.id == $id)] | length == 1' "$response_file" >/dev/null

outsider=$(jq -nc --arg email "logs-outsider-$test_id@example.test" --arg slug "logs-outsider-$test_id" \
  '{email:$email,password:"Test-only-password-123456",displayName:"Outsider",organizationName:"Other Org",organizationSlug:$slug}')
status=$(request --header 'Content-Type: application/json' --data "$outsider" "$query_url/auth/register")
expect_status "$status" 201
outsider_token=$(jq -er '.data.accessToken' "$response_file")
status=$(request --get --header "Authorization: Bearer $outsider_token" \
  --data-urlencode "projectId=$project_id" "$query_url/logs")
expect_status "$status" 403

printf 'Log checks passed: key auth, accepted batch, ClickHouse readback, redaction, detail, deduplication, tenant isolation.\n'
