# KESTREL architecture

## Scope and delivery order

KESTREL begins as a Java 21 Spring Boot modular monolith, a Next.js TypeScript web application, and three stateful dependencies. Phase 1 delivers authenticated organization/project setup, project credentials, log and error ingestion, issue investigation, a log explorer, overview, and Telegram alerts through tested vertical slices. Tracing, metrics, infrastructure, and AI remain planned modules; their contracts are reserved without exposing unfinished UI.

The first implementation slice is **project creation → key issuance → log ingestion → log query → log detail**. Its acceptance gate requires tenant isolation, secret masking, duplicate handling, bounded intake, and an end-to-end test against PostgreSQL, ClickHouse, and Redis. The next slice adds exception grouping and issue investigation. Subsequent slices add dashboard aggregates, notification rules, and SDKs. The schema inventory and retention limits are in [data-model.md](data-model.md).

## Runtime components

```mermaid
flowchart LR
    SDK[Application SDK / OTel Collector] -->|project key, HTTPS| I[Ingestion API]
    Web[Next.js dashboard] -->|JWT, HTTPS| Q[Query API]
    I -->|validate, scrub, enqueue| R[(Redis Streams)]
    R --> W[Telemetry worker]
    W --> C[(ClickHouse)]
    W --> P[(PostgreSQL)]
    Q --> P
    Q --> C
    W --> N[Notification dispatcher]
```

Ingestion and query are separate Spring Boot processes using the same domain modules. They can scale independently. The intake process authenticates a hashed project key, bounds request size and record count, validates envelope fields, scrubs sensitive fields, then appends to a Redis Stream. A successful response means **accepted for processing**, not persisted to ClickHouse. The worker reads batches, checks a 30-day deduplication marker, writes to ClickHouse, and acknowledges only after the write. Redis Streams are an MVP buffer, not a permanent event archive; persistent volume and memory pressure alarms are mandatory. A dead-letter stream retains repeatedly failing records for inspection. A worker crash between storage and marker creation can produce a duplicate. Full production durability and stronger idempotency need a dedicated queue/storage design before high-volume enterprise traffic.

Queries always derive `organization_id` and allowed `project_id` values from the authenticated membership. The API never trusts a tenant ID from request bodies or query strings. ClickHouse reads include both tenant and project predicates. Worker writes get tenant and project IDs only from the validated API key context.

## Module boundaries

| Module | Owns | Depends on |
|---|---|---|
| `identity` | users, password hashes, sessions, JWT and refresh rotation | PostgreSQL |
| `organization` | organizations, membership, teams, invitations, RBAC | identity |
| `project` | projects, environments, key hashes, key rotation, retention | organization |
| `ingestion` | API key auth, validation, payload limits, scrubbing, queue publish | project, Redis |
| `processing` | queue consumption, batching, retries, dead letter | ingestion contracts, ClickHouse |
| `logs` | log search, details, saved queries, export | ClickHouse, project |
| `issues` | fingerprinting, issue state, occurrences, comments | processing, PostgreSQL, ClickHouse |
| `overview` | bounded aggregates for dashboard | logs, issues |
| `alerts` | rules, evaluation, cooldown, acknowledgement | issues, overview |
| `notifications` | Telegram delivery and attempts | alerts |

Later modules have separate packages and migrations: `tracing`, `performance`, `metrics`, `releases`, `infrastructure`, `uptime`, `cron`, `integrations`, and `analysis`. Modules exchange DTOs or domain events, not each other's repositories. No HTTP call is needed between modules in the monolith.

## Data ownership and operations

- PostgreSQL stores transactional metadata and issue workflow. Flyway owns migrations. UUIDs are generated server-side. Every tenant-owned row includes or is reachable through an organization ID. Foreign keys and unique constraints enforce relationships.
- ClickHouse stores append-oriented telemetry. Every table carries organization and project IDs. Monthly partitions and a 30-day MVP TTL bound storage; project-specific retention requires a later migration and controlled deletion workflow. Full-text search uses a token index and bounded time window. Search semantics are token matching, not arbitrary regex over an unlimited range.
- Redis stores short-lived cache/rate counters and the intake stream. Authentication and relational metadata do not depend on Redis cache correctness.
- UTC is used for persisted timestamps and API responses. The UI formats times in the user's timezone.
- All services expose liveness and readiness health checks; readiness tests dependencies required for that process. Structured operational logs must exclude ingest payloads and credentials.

## Security invariants

Passwords use an adaptive password hash. Project keys and refresh tokens are stored as hashes; the plaintext is displayed only when created or rotated. JWT claims carry user identity and expiry, while membership and project access are checked server-side. Every mutation has a permission check and an audit entry. Ingest payloads reject oversized or malformed requests and strip passwords, cookies, tokens, authorization headers, and configured sensitive attributes before queueing. TLS is required outside local development. The local Compose credentials are development defaults only.

## Repository layout

```text
src/backend/          Spring Boot modules and Flyway migrations
src/frontend/         Next.js dashboard and shared UI components
src/sdk/              Phase 1 client SDKs as they are implemented
tests/                Cross-service acceptance and contract tests
infra/                ClickHouse bootstrap, deployment, and proxy files
docs/                 Architecture, contracts, roadmap, and decisions
compose.yaml          Local stateful dependencies
```

The backend will expose separate `ingest` and `query` runtime profiles from one build. The frontend will call only the query API; it never receives project ingest secrets after initial creation.

