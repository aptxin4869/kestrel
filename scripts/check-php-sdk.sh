#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
command -v php >/dev/null || { printf 'PHP 8.2+ is required.\n' >&2; exit 1; }
php -r 'exit(PHP_VERSION_ID >= 80200 && extension_loaded("curl") && extension_loaded("json") ? 0 : 1);' \
  || { printf 'PHP 8.2+ with cURL and JSON is required.\n' >&2; exit 1; }
bash scripts/check-logs.sh
query_address=$(docker compose --profile app port backend 8080)
ingest_address=$(docker compose --profile app port ingest 8080)
KESTREL_QUERY_URL="http://127.0.0.1:${query_address##*:}" \
KESTREL_INGEST_URL="http://127.0.0.1:${ingest_address##*:}" \
php scripts/check-php-sdk.php
