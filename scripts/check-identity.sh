#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
command -v jq >/dev/null || { printf 'jq is required for this check.\n' >&2; exit 1; }

bash scripts/check-backend.sh
backend_address=$(docker compose --profile app port backend 8080)
base_url="http://127.0.0.1:${backend_address##*:}/api/v1"
response_file=$(mktemp)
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
password='Test-only-password-123456'
register_payload=$(jq -nc --arg email "owner-$test_id@example.test" --arg password "$password" \
  --arg slug "identity-$test_id" \
  '{email:$email,password:$password,displayName:"Test Owner",organizationName:"Identity Test",organizationSlug:$slug}')
status=$(request --header 'Content-Type: application/json' --data "$register_payload" "$base_url/auth/register")
expect_status "$status" 201
organization_id=$(jq -er '.data.organizationId' "$response_file")
access_token=$(jq -er '.data.accessToken' "$response_file")
refresh_token=$(jq -er '.data.refreshToken' "$response_file")

status=$(request "$base_url/organizations")
expect_status "$status" 401
jq -e '.error.code == "UNAUTHENTICATED"' "$response_file" >/dev/null
status=$(request --header "Authorization: Bearer $access_token" "$base_url/organizations")
expect_status "$status" 200
jq -e --arg org "$organization_id" 'any(.data[]; .id == $org and .role == "OWNER")' "$response_file" >/dev/null

project_payload=$(jq -nc --arg slug "api-$test_id" '{slug:$slug,name:"Test API"}')
status=$(request --header "Authorization: Bearer $access_token" --header 'Content-Type: application/json' \
  --data "$project_payload" "$base_url/organizations/$organization_id/projects")
expect_status "$status" 201
project_id=$(jq -er '.data.id' "$response_file")

status=$(request --header "Authorization: Bearer $access_token" --header 'Content-Type: application/json' \
  --data '{"name":"Test SDK"}' "$base_url/projects/$project_id/keys")
expect_status "$status" 201
key_id=$(jq -er '.data.id' "$response_file")
jq -e '.data.key | startswith("kst_")' "$response_file" >/dev/null
status=$(request --header "Authorization: Bearer $access_token" "$base_url/projects/$project_id/keys")
expect_status "$status" 200
jq -e 'all(.data[]; has("key") | not)' "$response_file" >/dev/null

status=$(request --header "Authorization: Bearer $access_token" \
  --request POST "$base_url/projects/$project_id/keys/$key_id/rotate")
expect_status "$status" 201
jq -e '.data.key | startswith("kst_")' "$response_file" >/dev/null

second_payload=$(jq -nc --arg email "outsider-$test_id@example.test" --arg password "$password" \
  --arg slug "outsider-$test_id" \
  '{email:$email,password:$password,displayName:"Outsider",organizationName:"Other Org",organizationSlug:$slug}')
status=$(request --header 'Content-Type: application/json' --data "$second_payload" "$base_url/auth/register")
expect_status "$status" 201
outsider_token=$(jq -er '.data.accessToken' "$response_file")
status=$(request --header "Authorization: Bearer $outsider_token" \
  "$base_url/organizations/$organization_id/projects")
expect_status "$status" 403
status=$(request --header "Authorization: Bearer $outsider_token" \
  "$base_url/projects/$project_id/keys")
expect_status "$status" 403

refresh_payload=$(jq -nc --arg token "$refresh_token" '{refreshToken:$token}')
status=$(request --header 'Content-Type: application/json' --data "$refresh_payload" "$base_url/auth/refresh")
expect_status "$status" 200
replacement_token=$(jq -er '.data.refreshToken' "$response_file")
status=$(request --header 'Content-Type: application/json' --data "$refresh_payload" "$base_url/auth/refresh")
expect_status "$status" 401
replacement_payload=$(jq -nc --arg token "$replacement_token" '{refreshToken:$token}')
status=$(request --header 'Content-Type: application/json' --data "$replacement_payload" "$base_url/auth/refresh")
expect_status "$status" 401

printf 'Identity checks passed: registration, JWT access, projects, one-time keys, rotation, tenant isolation, refresh reuse.\n'
