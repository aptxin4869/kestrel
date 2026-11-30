# Delivery plan and technical risks

## Milestone gates

1. **Foundation:** architecture and module boundaries reviewed; schema and contracts checked; Compose services start and pass health checks; migration runs twice without error; README commands work from root.
2. **Identity and tenancy:** registration or bootstrap, login, token rotation, organization memberships, project creation, environments, key issue/rotation. Tests prove a user cannot read or modify another organization.
3. **Logs:** key-authenticated asynchronous intake, scrubbing, batching, retry/dead letter, idempotent ClickHouse insert, filtered explorer and detail. Tests send real logs through the API and read them back, including a spike and unavailable queue.
4. **Errors and issues:** exception intake, stable grouping, occurrences, stack frames, assignment, status, comments, and history. Tests prove grouping, regression, and workflow transitions.
5. **Overview and alerts:** bounded aggregates, functional dashboard, Telegram rule evaluation, cooldown, delivery history, and acknowledgement. Tests use a fake Telegram endpoint.
6. **SDKs and Phase 1 hardening:** Node.js, Java, and PHP/Laravel clients, API documentation, health checks, structured logging, CI, and deployment documentation. Compatibility and end-to-end tests must pass.

The UI in `UI.md` guides the design system and eventual page set. During Phase 1, only pages backed by completed slices are navigable. Mock telemetry is permitted only in a separately marked design prototype.

## Risks and controls

| Risk | Control and verification |
|---|---|
| Error spike overwhelms storage or dashboard | Separate intake/query processes, per-project rate limits, bounded queue, batch worker, query timeouts, load test |
| Redis Stream loss or memory exhaustion | AOF persistence, pending/dead-letter monitoring, capacity alarms; durable broker before enterprise scale |
| Cross-tenant data exposure | Server-derived tenant scope, composite keys where possible, authorization integration tests for every query/mutation |
| Secrets or PII in telemetry | Scrub before queue, reject oversized nested values, regression tests for headers, cookies, tokens and custom fields |
| Duplicate events from retries | Client event IDs, worker deduplication window, idempotency integration test |
| Expensive ClickHouse search | Mandatory project/time bounds, token index, row/timeout caps, query performance test |
| Mutable retention requirements | Start with 30-day global TTL; implement tenant-specific policy only with migration/deletion design |
| Notification storms | Rule cooldown, deduplication, retry limits, delivery state and acknowledgement |
| Local environment drift | Pinned image families, checked migrations, root-level commands and CI smoke test |

## Architecture decisions pending implementation

- Choose the exact Redis Stream consumer recovery policy and deduplication ledger after measuring replay behavior.
- Choose a durable broker when throughput and recovery requirements exceed the local Redis stream design.
- Define project-specific retention with ClickHouse partition/deletion costs measured, rather than promising arbitrary per-row TTL.
- Set production key management, TLS termination, backup, and restore procedures for the deployment environment.

