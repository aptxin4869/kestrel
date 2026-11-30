#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."

docker compose --profile app up -d --build --wait --wait-timeout 300 backend

backend_address=$(docker compose --profile app port backend 8080)
backend_port=${backend_address##*:}

health_url="http://127.0.0.1:${backend_port}/actuator/health/readiness"
for attempt in $(seq 1 90); do
  if health_response=$(curl --fail --silent --max-time 3 "$health_url") \
    && [[ "$health_response" == *'"status":"UP"'* ]]; then
    printf 'Backend ready on http://127.0.0.1:%s\n' "$backend_port"
    exit 0
  fi
  sleep 2
done

printf 'Readiness response:\n' >&2
curl --include --silent --show-error --max-time 5 "$health_url" >&2 || true
docker compose --profile app ps >&2
docker compose --profile app logs --tail=200 backend >&2
printf 'Backend did not become ready.\n' >&2
exit 1
