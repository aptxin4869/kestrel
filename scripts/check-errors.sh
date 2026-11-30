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
for attempt in $(seq 1 90); do
  if curl --fail --silent --max-time 3 "http://127.0.0.1:${ingest_address##*:}/actuator/health/readiness" | grep -q '"status":"UP"'; then break; fi
  sleep 2
done
worker_ready=false
for attempt in $(seq 1 90); do
  worker_logs=$(docker compose --profile app logs --no-color --tail=100 worker 2>/dev/null)
  if [[ "$worker_logs" == *'Started KestrelApplication'* ]]; then worker_ready=true; break; fi
  if [[ "$worker_logs" == *'Application run failed'* ]]; then break; fi
  sleep 2
done
if [[ "$worker_ready" != true ]]; then
  docker compose --profile app logs --tail=100 worker >&2
  printf 'Error worker did not become ready.\n' >&2
  exit 1
fi
response_file=$(mktemp)
chmod 600 "$response_file"
trap 'rm -f "$response_file"' EXIT
request() { curl --silent --show-error --output "$response_file" --write-out '%{http_code}' "$@"; }
expect() { if [[ "$1" != "$2" ]]; then printf 'Expected HTTP %s, got %s: ' "$2" "$1" >&2; cat "$response_file" >&2; exit 1; fi; }

test_id="$(date +%s)-$$"
registration=$(jq -nc --arg email "errors-$test_id@example.test" --arg slug "errors-$test_id" \
  '{email:$email,password:"Test-only-password-123456",displayName:"Error Test",organizationName:"Error Test Org",organizationSlug:$slug}')
status=$(request --header 'Content-Type: application/json' --data "$registration" "$query_url/auth/register")
expect "$status" 201
org_id=$(jq -er '.data.organizationId' "$response_file")
user_id=$(jq -er '.data.userId' "$response_file")
token=$(jq -er '.data.accessToken' "$response_file")
status=$(request --header "Authorization: Bearer $token" --header 'Content-Type: application/json' \
  --data '{"slug":"checkout","name":"Checkout"}' "$query_url/organizations/$org_id/projects")
expect "$status" 201
project_id=$(jq -er '.data.id' "$response_file")
status=$(request --header "Authorization: Bearer $token" --header 'Content-Type: application/json' \
  --data '{"name":"Error Test SDK"}' "$query_url/projects/$project_id/keys")
expect "$status" 201
key=$(jq -er '.data.key' "$response_file")
event_id=$(uuidgen | tr '[:upper:]' '[:lower:]')
timestamp=$(date -u +%Y-%m-%dT%H:%M:%SZ)
batch=$(jq -nc --arg id "$event_id" --arg timestamp "$timestamp" \
  '{events:[{id:$id,timestamp:$timestamp,environment:"production",service:"checkout-api",exception:{type:"PaymentError",message:"Order 42 failed password=private-test",frames:[{file:"src/payments.ts",function:"charge",line:12,column:4,inApp:true}]},traceId:"4bf92f3577b34da6a3ce929d0e0e4736",attributes:{token:"private-test",order:42}}]}')
status=$(request --header 'Content-Type: application/json' --header 'Authorization: Kestrel invalid' --data "$batch" "$ingest_url/ingest/events")
expect "$status" 401
status=$(request --header 'Content-Type: application/json' --header "Authorization: Kestrel $key" --data "$batch" "$ingest_url/ingest/events")
expect "$status" 202
jq -e '.data.accepted == 1' "$response_file" >/dev/null
found=false
for attempt in $(seq 1 60); do
  status=$(request --get --header "Authorization: Bearer $token" --data-urlencode "projectId=$project_id" "$query_url/issues")
  expect "$status" 200
  if jq -e 'any(.data[]; .exceptionType == "PaymentError")' "$response_file" >/dev/null; then found=true; break; fi
  sleep 2
done
if [[ "$found" != true ]]; then docker compose --profile app logs --tail=100 worker >&2; printf 'Error did not become queryable.\n' >&2; exit 1; fi
issue_id=$(jq -er '.data[] | select(.exceptionType == "PaymentError") | .id' "$response_file")
status=$(request --get --header "Authorization: Bearer $token" --data-urlencode "projectId=$project_id" "$query_url/issues/$issue_id")
expect "$status" 200
jq -e '.data.occurrenceCount == 1 and (.data.occurrences[0].event.message | contains("private-test") | not) and (.data.occurrences[0].event.attributes | has("token") | not)' "$response_file" >/dev/null
status=$(request --header 'Content-Type: application/json' --header "Authorization: Bearer $token" \
  --data '{"status":"RESOLVED"}' --request PATCH "$query_url/issues/$issue_id?projectId=$project_id")
expect "$status" 200
jq -e '.data.status == "RESOLVED"' "$response_file" >/dev/null
status=$(request --header 'Content-Type: application/json' --header "Authorization: Kestrel $key" --data "$batch" "$ingest_url/ingest/events")
expect "$status" 202
second_id=$(uuidgen | tr '[:upper:]' '[:lower:]')
second=$(jq -c --arg id "$second_id" '.events[0].id=$id | .events[0].exception.message="Order 99 failed password=other-secret"' <<< "$batch")
status=$(request --header 'Content-Type: application/json' --header "Authorization: Kestrel $key" --data "$second" "$ingest_url/ingest/events")
expect "$status" 202
regressed=false
for attempt in $(seq 1 60); do
  status=$(request --get --header "Authorization: Bearer $token" --data-urlencode "projectId=$project_id" "$query_url/issues/$issue_id")
  expect "$status" 200
  if jq -e '.data.status == "ONGOING" and .data.occurrenceCount == 2' "$response_file" >/dev/null; then regressed=true; break; fi
  sleep 2
done
[[ "$regressed" == true ]] || { printf 'Issue grouping or regression failed.\n' >&2; exit 1; }
status=$(request --get --header "Authorization: Bearer $token" --data-urlencode "projectId=$project_id" "$query_url/issues/assignees")
expect "$status" 200
jq -e --arg user "$user_id" 'any(.data[]; .userId == $user)' "$response_file" >/dev/null
status=$(request --header 'Content-Type: application/json' --header "Authorization: Bearer $token" \
  --data '{"severity":"HIGH"}' --request PATCH "$query_url/issues/$issue_id/severity?projectId=$project_id")
expect "$status" 200
jq -e '.data.severity == "HIGH" and any(.data.history[]; .action == "severity.changed")' "$response_file" >/dev/null
status=$(request --header 'Content-Type: application/json' --header "Authorization: Bearer $token" \
  --data "$(jq -nc --arg id "$user_id" '{userId:$id}')" --request PUT "$query_url/issues/$issue_id/assignment?projectId=$project_id")
expect "$status" 200
jq -e --arg user "$user_id" '.data.assignee.userId == $user and any(.data.history[]; .action == "assignment.changed")' "$response_file" >/dev/null
status=$(request --header 'Content-Type: application/json' --header "Authorization: Bearer $token" \
  --data '{"body":"Investigating payment timeout"}' "$query_url/issues/$issue_id/comments?projectId=$project_id")
expect "$status" 201
jq -e '.data.comments[0].body == "Investigating payment timeout" and any(.data.history[]; .action == "comment.created")' "$response_file" >/dev/null
status=$(request --header "Authorization: Bearer $token" --request DELETE "$query_url/issues/$issue_id/assignment?projectId=$project_id")
expect "$status" 200
jq -e '.data.assignee == null' "$response_file" >/dev/null
stored=false
for attempt in $(seq 1 30); do
  rows=$(docker compose --profile app exec -T clickhouse sh -c \
    'clickhouse-client --user "$CLICKHOUSE_USER" --password "$CLICKHOUSE_PASSWORD" --query "SELECT count() FROM kestrel.error_events WHERE id = {id:UUID}" --param_id="$1"' sh "$event_id")
  if [[ "$rows" -ge 1 ]]; then stored=true; break; fi
  sleep 2
done
[[ "$stored" == true ]] || { printf 'Error event was not stored in ClickHouse.\n' >&2; exit 1; }
outsider=$(jq -nc --arg email "errors-outsider-$test_id@example.test" --arg slug "errors-outsider-$test_id" \
  '{email:$email,password:"Test-only-password-123456",displayName:"Outsider",organizationName:"Other Org",organizationSlug:$slug}')
status=$(request --header 'Content-Type: application/json' --data "$outsider" "$query_url/auth/register")
expect "$status" 201
outsider_token=$(jq -er '.data.accessToken' "$response_file")
outsider_id=$(jq -er '.data.userId' "$response_file")
status=$(request --get --header "Authorization: Bearer $outsider_token" --data-urlencode "projectId=$project_id" "$query_url/issues")
expect "$status" 403
status=$(request --header 'Content-Type: application/json' --header "Authorization: Bearer $outsider_token" \
  --data '{"body":"Should be forbidden"}' "$query_url/issues/$issue_id/comments?projectId=$project_id")
expect "$status" 403
printf "INSERT INTO memberships (organization_id, user_id, role) VALUES ('%s', '%s', 'VIEWER');\n" \
  "$org_id" "$outsider_id" | docker compose --profile app exec -T postgres sh -c \
  'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' >/dev/null
status=$(request --get --header "Authorization: Bearer $outsider_token" --data-urlencode "projectId=$project_id" "$query_url/issues/$issue_id")
expect "$status" 200
status=$(request --header 'Content-Type: application/json' --header "Authorization: Bearer $outsider_token" \
  --data '{"status":"IGNORED"}' --request PATCH "$query_url/issues/$issue_id?projectId=$project_id")
expect "$status" 403
printf 'Error checks passed: key auth, grouping, redaction, deduplication, regression, status, severity, assignment, comments, history, tenant isolation.\n'
