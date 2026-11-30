# Deployment and operations

## Current deployment profile

The checked Compose stack is a local and single-host staging setup. It binds its public ports to `127.0.0.1`, uses one ingestion worker, and has development credential defaults. It is not a production manifest. Do not expose the default ports directly to the internet. A production rollout needs a TLS reverse proxy for the frontend and ingestion API, a secret store, managed backups, and an external availability monitor.

## Configuration

Copy `.env.example` to `.env` for local use and set unique values for `POSTGRES_PASSWORD`, `CLICKHOUSE_PASSWORD`, `REDIS_PASSWORD`, and `JWT_SECRET` before using real data. `JWT_SECRET` must be at least 32 bytes. Set `TELEGRAM_BOT_TOKEN` only if Telegram delivery is required. Keep `.env` out of version control; the repository ignores it. Set `TELEGRAM_API_BASE_URL` only for a controlled Telegram proxy or the fake test server. The frontend public origin must match the browser URL exactly; Compose derives it from `FRONTEND_HOST_PORT` for local use.

| Service | Internal dependency | Local host port |
|---|---|---|
| Query backend | PostgreSQL, Redis, ClickHouse | `BACKEND_HOST_PORT` (default 18080) |
| Ingestion | PostgreSQL, Redis | `INGEST_HOST_PORT` (default 18081) |
| Frontend | Query backend | `FRONTEND_HOST_PORT` (default 13000) |
| Worker | PostgreSQL, Redis, ClickHouse | No host port |

Project keys belong only in the monitored application's secret configuration. The browser receives them once at issue or rotation. Store Telegram bot tokens on the server, never in alert rule JSON or the browser.

## Staging rollout

From the repository root, with Docker Compose v2:

```sh
docker compose --profile app config --quiet
docker compose --profile app up -d --build --wait --wait-timeout 300
docker compose --profile app ps
```

The backend applies versioned PostgreSQL migrations on startup before ingestion and workers are recreated. ClickHouse bootstrap scripts run only for a new volume. Check readiness through `/actuator/health/readiness` on the query and ingestion APIs, and inspect worker startup logs. Do not edit an applied Flyway migration or the ClickHouse bootstrap file to change an existing deployment; add a new migration and a matching acceptance check.

Run `bash scripts/check-ci.sh` in an isolated staging stack. The acceptance scripts create test accounts and telemetry; `check-alerts.sh` temporarily replaces the worker's Telegram destination with a local fake endpoint and restores it afterward. They are not intended for a shared production stack.

## Monitoring and recovery

Console logs are newline-delimited JSON with timestamp, level, logger, message, optional exception fields, and `requestId` for request work. Collect container stdout and stderr. Check Redis stream depth and pending entries for `kestrel:logs:v1` and `kestrel:errors:v1`, plus dead-letter streams `kestrel:logs:dead:v1` and `kestrel:errors:dead:v1`. Alert delivery state is stored in PostgreSQL `notification_deliveries`.

Back up PostgreSQL before migrations. A logical snapshot can be taken from the root with:

```sh
docker compose exec -T postgres sh -c 'pg_dump -Fc -U "$POSTGRES_USER" -d "$POSTGRES_DB"' > kestrel-postgres.dump
```

Protect the dump like a credential because it contains user and telemetry metadata. ClickHouse and Redis require separate, coordinated backups of their persistent volumes or service-native backup mechanisms. Test restoring all three stores together in staging; a PostgreSQL-only restore can leave issue state out of sync with ClickHouse and Redis. No automatic backup job is provided by this repository.

To roll back a failed application release, restore the previous image after checking migration compatibility. Flyway migrations are forward-only here; restoring data from a coordinated snapshot may be necessary when a migration changes schema incompatibly. Keep ingestion stopped during a data restore, then start query, ingestion, and worker roles and inspect their readiness and queues.

Current limits: ClickHouse telemetry has a 30-day TTL, while PostgreSQL occurrence and history rows do not yet have automated retention. Redis streams use AOF and one worker consumer name; do not add multiple worker replicas until consumer ownership and pending-entry recovery are designed. A crash between a ClickHouse write and its deduplication marker can duplicate a telemetry row. Telegram delivery is at least once, so a crash after a successful send can produce a duplicate notification.
