#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
mode=${1:-all}
if [[ "$mode" != all && "$mode" != static && "$mode" != integration ]]; then
  printf 'Usage: bash scripts/check-ci.sh [all|static|integration]\n' >&2
  exit 2
fi

if [[ "$mode" == all || "$mode" == static ]]; then
  docker compose --profile app config --quiet
  php src/sdk/php/tests/run.php
  npm test --prefix src/sdk/node
  bash scripts/check-java-sdk.sh
  docker compose --profile app build backend frontend
fi

if [[ "$mode" == all || "$mode" == integration ]]; then
  bash scripts/check-foundation.sh
  bash scripts/check-identity.sh
  bash scripts/check-logs.sh
  bash scripts/check-errors.sh
  bash scripts/check-overview.sh
  bash scripts/check-alerts.sh
  node scripts/check-node-sdk.mjs
  bash scripts/check-java-sdk-integration.sh
  bash scripts/check-php-sdk.sh
  bash scripts/check-frontend.sh
fi

printf 'CI %s checks passed.\n' "$mode"
