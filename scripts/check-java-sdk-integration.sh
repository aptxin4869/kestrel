#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
command -v jq >/dev/null || { printf 'jq is required.\n' >&2; exit 1; }
bash scripts/check-logs.sh
query_address=$(docker compose --profile app port backend 8080)
ingest_address=$(docker compose --profile app port ingest 8080)
query_url="http://127.0.0.1:${query_address##*:}/api/v1"
response_file=$(mktemp)
chmod 600 "$response_file"
trap 'rm -f "$response_file"' EXIT
request() { curl --silent --show-error --output "$response_file" --write-out '%{http_code}' "$@"; }
expect() { if [[ "$1" != "$2" ]]; then printf 'Expected HTTP %s, got %s: ' "$2" "$1" >&2; cat "$response_file" >&2; exit 1; fi; }
test_id="$(date +%s)-$$"
registration=$(jq -nc --arg email "java-sdk-$test_id@example.test" --arg slug "java-sdk-$test_id" \
  '{email:$email,password:"Test-only-password-123456",displayName:"Java SDK Test",organizationName:"Java SDK Org",organizationSlug:$slug}')
status=$(request --header 'Content-Type: application/json' --data "$registration" "$query_url/auth/register")
expect "$status" 201
org_id=$(jq -er '.data.organizationId' "$response_file")
access_token=$(jq -er '.data.accessToken' "$response_file")
status=$(request --header "Authorization: Bearer $access_token" --header 'Content-Type: application/json' \
  --data '{"slug":"sample-api","name":"Sample API"}' "$query_url/organizations/$org_id/projects")
expect "$status" 201
project_id=$(jq -er '.data.id' "$response_file")
status=$(request --header "Authorization: Bearer $access_token" --header 'Content-Type: application/json' \
  --data '{"name":"Java SDK integration"}' "$query_url/projects/$project_id/keys")
expect "$status" 201
api_key=$(jq -er '.data.key' "$response_file")
sdk_host=host.docker.internal
network_args=()
if [[ "$(uname -s)" == Linux ]]; then
  sdk_host=127.0.0.1
  network_args=(--network host)
fi
docker run --rm "${network_args[@]}" -v "$PWD/src/sdk/java:/workspace" -w /workspace \
  -e KESTREL_QUERY_URL="http://$sdk_host:${query_address##*:}" \
  -e KESTREL_INGEST_URL="http://$sdk_host:${ingest_address##*:}" \
  -e KESTREL_API_KEY="$api_key" -e KESTREL_PROJECT_ID="$project_id" \
  -e KESTREL_ACCESS_TOKEN="$access_token" maven:3.9-eclipse-temurin-21 \
  mvn -B -ntp test -Dtest=KestrelLiveTest
printf 'Java SDK integration check passed.\n'
