#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
command -v jq >/dev/null || { printf 'jq is required for this check.\n' >&2; exit 1; }
bash scripts/check-backend.sh
docker compose --profile app up -d --build --wait --wait-timeout 300 frontend
frontend_address=$(docker compose --profile app port frontend 3000)
frontend_port=${frontend_address##*:}

for attempt in $(seq 1 60); do
  if curl --fail --silent --max-time 3 "http://127.0.0.1:${frontend_port}/" | grep -q 'KESTREL'; then
    break
  fi
  sleep 2
done

base_url="http://127.0.0.1:${frontend_port}"
if ! curl --fail --silent --max-time 3 "$base_url/" | grep -q 'KESTREL'; then
  docker compose --profile app logs --tail=150 frontend >&2
  printf 'Frontend did not become ready.\n' >&2
  exit 1
fi

cookie_jar=$(mktemp)
response_file=$(mktemp)
chmod 600 "$cookie_jar" "$response_file"
trap 'rm -f "$cookie_jar" "$response_file"' EXIT
test_id="$(date +%s)-$$"
payload=$(jq -nc --arg email "web-$test_id@example.test" --arg slug "web-$test_id" \
  '{email:$email,password:"Test-only-password-123456",displayName:"Web Test",organizationName:"Web Test Org",organizationSlug:$slug}')
status=$(curl --silent --show-error --cookie "$cookie_jar" --cookie-jar "$cookie_jar" \
  --output "$response_file" --write-out '%{http_code}' \
  --header "Origin: $base_url" --header 'Content-Type: application/json' \
  --data "$payload" "$base_url/api/auth/register")
if [[ "$status" != "201" ]]; then
  printf 'Frontend registration returned HTTP %s\n' "$status" >&2
  cat "$response_file" >&2
  exit 1
fi
jq -e '.data | (has("accessToken") or has("refreshToken")) | not' "$response_file" >/dev/null
organization_id=$(jq -er '.data.organizationId' "$response_file")

status=$(curl --silent --show-error --cookie "$cookie_jar" --cookie-jar "$cookie_jar" \
  --output "$response_file" --write-out '%{http_code}' "$base_url/api/organizations")
if [[ "$status" != "200" ]]; then
  printf 'Frontend authenticated proxy returned HTTP %s\n' "$status" >&2
  cat "$response_file" >&2
  exit 1
fi
jq -e --arg org "$organization_id" 'any(.data[]; .id == $org)' "$response_file" >/dev/null

status=$(curl --silent --show-error --cookie "$cookie_jar" --cookie-jar "$cookie_jar" \
  --output "$response_file" --write-out '%{http_code}' \
  --header "Origin: $base_url" --header 'Content-Type: application/json' \
  --data '{"slug":"web-check","name":"Web Check"}' \
  "$base_url/api/organizations/$organization_id/projects")
if [[ "$status" != "201" ]]; then
  printf 'Frontend project creation returned HTTP %s\n' "$status" >&2
  cat "$response_file" >&2
  exit 1
fi
project_id=$(jq -er '.data.id' "$response_file")
status=$(curl --silent --show-error --cookie "$cookie_jar" --cookie-jar "$cookie_jar" \
  --output "$response_file" --write-out '%{http_code}' \
  --get --data-urlencode "projectId=$project_id" "$base_url/api/logs")
if [[ "$status" != "200" ]]; then
  printf 'Frontend log proxy returned HTTP %s\n' "$status" >&2
  cat "$response_file" >&2
  exit 1
fi
jq -e '.data | type == "array"' "$response_file" >/dev/null

status=$(curl --silent --show-error --cookie "$cookie_jar" --cookie-jar "$cookie_jar" \
  --output "$response_file" --write-out '%{http_code}' \
  --get --data-urlencode "projectId=$project_id" "$base_url/api/alerts/rules")
if [[ "$status" != "200" ]]; then
  printf 'Frontend alert rule proxy returned HTTP %s\n' "$status" >&2
  cat "$response_file" >&2
  exit 1
fi
jq -e '.data | type == "array"' "$response_file" >/dev/null

status=$(curl --silent --show-error --cookie "$cookie_jar" --cookie-jar "$cookie_jar" \
  --output "$response_file" --write-out '%{http_code}' \
  --get --data-urlencode "projectId=$project_id" "$base_url/api/overview")
if [[ "$status" != "200" ]]; then
  printf 'Frontend overview proxy returned HTTP %s\n' "$status" >&2
  cat "$response_file" >&2
  exit 1
fi
jq -e '.data.metrics.logEvents >= 0 and .data.issues.unresolved >= 0' "$response_file" >/dev/null

status=$(curl --silent --show-error --cookie "$cookie_jar" --cookie-jar "$cookie_jar" \
  --output "$response_file" --write-out '%{http_code}' \
  --get --data-urlencode "projectId=$project_id" "$base_url/api/issues")
if [[ "$status" != "200" ]]; then
  printf 'Frontend issue proxy returned HTTP %s\n' "$status" >&2
  cat "$response_file" >&2
  exit 1
fi
jq -e '.data | type == "array"' "$response_file" >/dev/null
status=$(curl --silent --show-error --cookie "$cookie_jar" --cookie-jar "$cookie_jar" \
  --output "$response_file" --write-out '%{http_code}' \
  --get --data-urlencode "projectId=$project_id" "$base_url/api/issues/assignees")
if [[ "$status" != "200" ]]; then
  printf 'Frontend assignee proxy returned HTTP %s\n' "$status" >&2
  cat "$response_file" >&2
  exit 1
fi
jq -e '.data | type == "array"' "$response_file" >/dev/null

status=$(curl --silent --show-error --cookie "$cookie_jar" --cookie-jar "$cookie_jar" \
  --output "$response_file" --write-out '%{http_code}' \
  --header 'Origin: https://untrusted.example' --header 'Content-Type: application/json' \
  --data '{"slug":"forbidden","name":"Forbidden"}' \
  "$base_url/api/organizations/$organization_id/projects")
if [[ "$status" != "403" ]]; then
  printf 'Frontend origin check returned HTTP %s, expected 403\n' "$status" >&2
  exit 1
fi

printf 'Frontend ready on %s; cookie proxy, overview, log, issue and alert queries, and origin checks passed.\n' "$base_url"
