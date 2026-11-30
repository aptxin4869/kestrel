#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."

docker compose config --quiet
docker compose up -d --wait

check_db="kestrel_check_$$"
cleanup() {
  docker compose exec -T postgres sh -c "dropdb --if-exists -U \"\$POSTGRES_USER\" '$check_db'" >/dev/null 2>&1 || true
}
trap cleanup EXIT

docker compose exec -T postgres sh -c "createdb -U \"\$POSTGRES_USER\" '$check_db'"
docker compose exec -T postgres sh -c "psql -v ON_ERROR_STOP=1 -U \"\$POSTGRES_USER\" -d '$check_db'" \
  < src/backend/src/main/resources/db/migration/V1__metadata.sql >/dev/null

metadata_tables=$(docker compose exec -T postgres sh -c \
  "psql -At -U \"\$POSTGRES_USER\" -d '$check_db' -c \"SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public' AND table_type = 'BASE TABLE'\"")
if [[ "$metadata_tables" != "18" ]]; then
  printf 'Expected 18 PostgreSQL tables; found %s\n' "$metadata_tables" >&2
  exit 1
fi

telemetry_tables=$(docker compose exec -T clickhouse sh -c \
  'clickhouse-client --user "$CLICKHOUSE_USER" --password "$CLICKHOUSE_PASSWORD" --query "SELECT count() FROM system.tables WHERE database = '\''kestrel'\'' AND name IN ('\''logs'\'', '\''error_events'\'', '\''spans'\'', '\''traces'\'', '\''transactions'\'', '\''metrics'\'')"')
if [[ "$telemetry_tables" != "6" ]]; then
  printf 'Expected 6 ClickHouse tables; found %s\n' "$telemetry_tables" >&2
  exit 1
fi

redis_ping=$(docker compose exec -T redis sh -c 'redis-cli -a "$REDIS_PASSWORD" --no-auth-warning ping')
if [[ "$redis_ping" != "PONG" ]]; then
  printf 'Redis did not return PONG\n' >&2
  exit 1
fi

printf 'Foundation checks passed: PostgreSQL migration (%s tables), ClickHouse (%s tables), Redis.\n' \
  "$metadata_tables" "$telemetry_tables"
