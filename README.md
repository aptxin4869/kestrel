# KESTREL

Application observability and log management. **Every Signal Matters.**

This repository contains the Phase 1 application. The product requirements are in [KESTREL.md](KESTREL.md), UI brief in [UI.md](UI.md), architecture in [docs/architecture.md](docs/architecture.md), data model in [docs/data-model.md](docs/data-model.md), interface direction in [docs/design-system.md](docs/design-system.md), [API reference](docs/api.md), [telemetry contracts](docs/contracts.md), [deployment guide](docs/deployment.md), and milestone gates in [docs/roadmap.md](docs/roadmap.md).

## Local dependencies

Required: Docker Engine with Compose v2. The backend build uses Java 21 and Maven 3.9; the frontend build uses Node.js 22. These runtimes run inside Docker. From the repository root:

```sh
cp .env.example .env
docker compose up -d
docker compose ps
docker compose down
```

Run the foundation gate after Docker is available:

```sh
bash scripts/check-foundation.sh
```

The script starts the Compose services, applies the PostgreSQL migration to a temporary database, checks the six ClickHouse tables and Redis, then removes its temporary database. It leaves the services running.

Compose starts PostgreSQL on `127.0.0.1:15432`, ClickHouse HTTP/native on `127.0.0.1:18123/19000`, and Redis on `127.0.0.1:16379`. Set `POSTGRES_HOST_PORT`, `CLICKHOUSE_HTTP_HOST_PORT`, `CLICKHOUSE_NATIVE_HOST_PORT`, or `REDIS_HOST_PORT` in `.env` if any host port is occupied. Internal container ports stay at 5432, 8123/9000, and 6379. Defaults in `.env.example` are for local development only. ClickHouse bootstrap SQL is in `infra/clickhouse/init/` and runs only when its data volume is first created. Database changes after first boot require a versioned migration, not editing an already-run bootstrap file.

The first PostgreSQL migration is at `src/backend/src/main/resources/db/migration/V1__metadata.sql`. Flyway applies it when the backend starts; Compose dependencies alone do not apply it.

## Backend bootstrap

The Spring Boot backend uses Java 21 and Maven 3.9 in its Docker build, so neither is required on the host. Build it, run Flyway, and check readiness from the repository root:

```sh
bash scripts/check-backend.sh
```

The backend listens on `127.0.0.1:18080` by default. Set `BACKEND_HOST_PORT` in `.env` if necessary. Set a unique 32-byte-or-longer `JWT_SECRET` before any non-local deployment. Run the identity acceptance check from the repository root (requires `jq`):

```sh
bash scripts/check-identity.sh
```

This check exercises registration, JWT access, project and key creation, key rotation, tenant isolation, and refresh-token reuse. It creates two local test organizations.

The Next.js workspace UI uses Node.js 22 in its Docker build. Build and check it from the repository root:

```sh
bash scripts/check-frontend.sh
```

Open `http://127.0.0.1:13000` to sign in, create a project, and manage ingestion keys. Set `FRONTEND_HOST_PORT` in `.env` if needed; Compose sets the corresponding public origin automatically. The web server proxies API calls to the backend and keeps session tokens in HTTP-only cookies.

## Log ingestion and explorer

The log path runs as separate query, ingestion, and worker processes from the same backend image. The ingestion API listens on `127.0.0.1:18081` by default; set `INGEST_HOST_PORT` in `.env` if needed. Run the end-to-end check from the repository root (requires `jq`, `uuidgen`, and `curl`):

```sh
bash scripts/check-logs.sh
bash scripts/check-frontend.sh
```

The first script creates local test accounts and a project, sends a real log with a project key, then verifies ClickHouse readback, redaction, deduplication, and tenant isolation. In the UI, select the project and open **Logs**. Log intake returns `202` once the batch is queued; the worker writes to ClickHouse asynchronously. Production deployment still needs stronger crash-safe deduplication and queue capacity monitoring.

The [Node.js SDK](src/sdk/node/README.md) has no runtime dependencies. Run its unit tests with `npm test --prefix src/sdk/node`, then its live integration check with `node scripts/check-node-sdk.mjs` after the log services are running.

The [Java SDK](src/sdk/java/README.md) targets Java 21 and supports the same log ingestion path with bounded batching, scrubbing, and retry. Run `bash scripts/check-java-sdk.sh` for unit tests and `bash scripts/check-java-sdk-integration.sh` for a real log readback through the local stack.

The [PHP/Laravel SDK](src/sdk/php/README.md) targets PHP 8.2+ with cURL. Run `php src/sdk/php/tests/run.php` for local unit tests and `bash scripts/check-php-sdk.sh` for a real log readback. Laravel service provider registration and end-of-request flushing are included.

## Error tracking

The error path accepts exception batches at `POST /api/v1/ingest/events` using a project key. The worker groups events into issues by project, environment, exception type, normalized message, and top application frame. Open **Issues** in the UI to inspect occurrences and change status. Existing project keys gain the `ingest:events` scope through migration V2.

Run the backend and frontend checks from the repository root:

```sh
bash scripts/check-errors.sh
bash scripts/check-frontend.sh
```

The error check verifies ingestion, grouping, redaction, replay deduplication, regression after resolution, status and severity changes, assignment, comments, history, and tenant isolation. PostgreSQL stores issue state and sanitized occurrence payloads; ClickHouse stores event telemetry. A crash between ClickHouse insertion and ledger update can duplicate a ClickHouse row, although the issue count remains deduplicated. Issue pagination and longer history access are planned next.

## Overview dashboard

The Overview page summarizes real logs, error events, affected users, active issues, and event volume for a selected project. Use the time, environment, and service filters to narrow the view. Validate the backend aggregation and frontend proxy with:

```sh
bash scripts/check-overview.sh
bash scripts/check-frontend.sh
```

The overview gate sends real telemetry and verifies aggregation, filters, and tenant isolation. Request throughput and latency need APM ingestion and are not shown yet.

## Error count alerts

Set `TELEGRAM_BOT_TOKEN` in `.env` for real Telegram delivery. In the **Alerts** page, create a rule with an error threshold, rolling window, cooldown, and Telegram chat ID. The worker evaluates processed errors and records each trigger and delivery result; editors can acknowledge alerts. A missing token records a failed delivery without blocking ingestion.

Run the alert gate from the repository root:

```sh
bash scripts/check-alerts.sh
bash scripts/check-frontend.sh
```

The alert gate starts a local fake Telegram server, verifies delivery, cooldown, acknowledgement, rule changes, and tenant isolation, then restores the worker's original Telegram configuration. This first alert condition covers error count only; other conditions and channels are future work.

## Phase 1 verification

Run the full local gate from the repository root after installing Docker Compose v2, Node.js 22, PHP 8.2+ with cURL, `jq`, `curl`, and `uuidgen`:

```sh
bash scripts/check-ci.sh
```

`bash scripts/check-ci.sh static` validates Compose, runs SDK unit tests, and builds backend and frontend images. `bash scripts/check-ci.sh integration` runs the local acceptance checks, including SDK readback. The full gate runs both. GitLab CI runs the gate on branches and merge requests using a dedicated shell runner tagged `kestrel-shell`. That runner needs Docker Compose v2, Node.js 22, PHP 8.2+ with cURL, `jq`, `curl`, and `uuidgen`, plus free local ports. GitHub Actions also runs the same gate on pushes and pull requests. Use an isolated stack: acceptance checks create accounts and telemetry, and the alert check temporarily recreates the worker.

The query and worker readiness groups include PostgreSQL, Redis, and ClickHouse. Ingestion readiness includes PostgreSQL and Redis. Backend console logs are JSON and include a request ID for HTTP request work. See the [deployment guide](docs/deployment.md) for configuration, monitoring, backups, and current operational limits.
