# Telemetry and API contracts

## Common rules

All paths are versioned under `/api/v1`. JSON uses camelCase. IDs are UUIDs except trace/span IDs, which follow OpenTelemetry hex encoding. Timestamps are RFC 3339 with an explicit offset and are stored in UTC. Every success response includes `requestId`; list responses include `data` and `page.nextCursor`. Errors use `{"error":{"code":"...","message":"...","details":[]},"requestId":"..."}`. Validation errors identify the field without echoing secrets or full payloads.

Browser endpoints use a short-lived JWT bearer token and membership-based RBAC. Ingestion uses `Authorization: Kestrel <project-key>`. The key selects the project and organization; neither is accepted as a client-provided authority. SDK retries use the same event ID.

## Log event, v1

```json
{
  "events": [
    {
      "id": "019acf55-4895-7c23-bf13-d35527398a11",
      "timestamp": "2026-11-30T00:00:00.000Z",
      "environment": "production",
      "service": "checkout-api",
      "level": "ERROR",
      "message": "Payment provider timed out",
      "traceId": "4bf92f3577b34da6a3ce929d0e0e4736",
      "spanId": "00f067aa0ba902b7",
      "requestId": "req_8X2",
      "userId": "usr_42",
      "attributes": {"http.status_code": 504},
      "resource": {"service.version": "1.4.2"}
    }
  ]
}
```

Required per event: `id`, `timestamp`, `environment`, `service`, `level`, `message`. Levels are `TRACE`, `DEBUG`, `INFO`, `WARN`, `ERROR`, `FATAL`. Events must be no more than 24 hours in the future or 30 days old. The v1 intake accepts uncompressed JSON only and limits the body to 1 MiB, the batch to 500 events, each event to 64 KiB, and each message to 16 KiB. Unknown top-level fields are rejected; `attributes` and `resource` accept scalar values and bounded nesting. Keys matching the sensitive-field policy are removed before storage, including nested values. A future schema version must be explicit, never inferred from extra fields.

`POST /api/v1/ingest/logs` returns `202 Accepted` with `{ "data": { "accepted": 1, "rejected": 0 }, "requestId": "..." }` after durable queue append. An invalid record rejects the whole batch with `400`. `401` means invalid key, `413` means oversize, `429` includes `Retry-After`, and `503` signals queue unavailable. SDKs retry `429`, `503`, and transport failures with bounded exponential backoff. Event IDs make ordinary replay safe through a 30-day Redis deduplication marker. A worker crash between a ClickHouse write and marker creation can still produce a duplicate; this needs stronger storage-level idempotency before enterprise-scale deployment.

## Error event, v1

`POST /api/v1/ingest/events` accepts a batch of 1–100 events with `id`, `timestamp`, `environment`, `service`, `exception: {type, message, frames}`, and optional `traceId`, `userId`, `release`, and `attributes`. Each frame has `file`, `function`, and optional `line`, `column`, `inApp`. The endpoint accepts a project key with `ingest:events` scope and returns `202` after Redis queue append. Messages, frames, and structured attributes are scrubbed before queueing. Fingerprint v1 hashes project ID, exception type, normalized message, and top in-app frame. The same event ID maps to one issue; a new occurrence on a resolved issue reopens it as `ONGOING`. Issue counts become visible after worker processing.

`GET /issues?projectId=...` returns up to 200 issues ordered by last occurrence; optional `status` filters them. `GET /issues/{id}?projectId=...` includes the 20 latest sanitized occurrences, affected user count, assignee, 100 latest comments, and 100 latest history entries. `PATCH /issues/{id}?projectId=...` accepts `{"status":"NEW|ONGOING|RESOLVED|IGNORED"}`. `PATCH /issues/{id}/severity` accepts `{"severity":"CRITICAL|HIGH|MEDIUM|LOW"}`. `GET /issues/assignees` lists eligible organization editors. `PUT` and `DELETE /issues/{id}/assignment` set or clear the assignee; `POST /issues/{id}/comments` adds a comment. Reads require organization membership; mutations require owner, admin, or member role. Pagination and longer history access remain future work.

`GET /overview?projectId=...` returns scoped log and error event counts, affected error users, unresolved and critical issue counts, a volume trend, and five recent issues. Optional `from`, `to`, `environment`, and `service` filters apply; the default range is 24 hours and the maximum range is 30 days. Event counts use unique event IDs to tolerate replay. Issue counts reflect current status for issues last seen in the range. Request throughput and latency are omitted until APM ingestion exists.

`GET /alerts/rules?projectId=...` lists error count rules. `POST /alerts/rules?projectId=...` and `PATCH /alerts/rules/{id}?projectId=...` accept `{name, threshold, windowMinutes, cooldownSeconds, telegramChatId, enabled}`; rule creation and update require owner or admin. Rules evaluate unique processed error events in a rolling window. `GET /alerts/history?projectId=...` returns the latest 100 triggers and delivery states. `POST /alerts/history/{id}/acknowledge?projectId=...` requires an organization editor. Telegram bot token and API base URL are server configuration, never part of the browser payload. Delivery retries up to three times; a missing bot token records a failed delivery. Email, webhook, escalation, and other alert conditions are future work.

## Reserved OpenTelemetry mapping

OTLP resource `service.name` maps to `service`; resource attributes map to `resource`; log body maps to `message`; severity text/number maps to KESTREL level; trace/span IDs remain unchanged. OTLP HTTP and gRPC adapters are Phase 2 and must pass through the same validation and scrubbing rules. Span and metric storage tables are provisioned in advance for schema review, but their endpoints are unavailable until implemented and tested.

## Query endpoints in delivery order

| Endpoint | Behavior |
|---|---|
| `POST /auth/register`, `POST /auth/login`, `POST /auth/refresh`, `POST /auth/logout` | Account and initial organization creation, 15-minute JWT, single-use 30-day refresh rotation, family revocation on reuse |
| `GET/POST /organizations` | Membership-filtered list and creation |
| `GET/POST /organizations/{id}/projects` | Project list and creation for authorized organization members |
| `POST /projects/{id}/keys` | Create a scoped ingest key; plaintext returned once |
| `POST /projects/{id}/keys/{keyId}/rotate` | Create replacement; old key expires after a five-minute grace period |
| `GET /logs` | Required `projectId`; optional `from`, `to` (default last hour), environment, service, level, text, traceId, requestId, userId, cursor, limit |
| `GET /logs/{id}` | One log, scoped to a permitted project |
| `GET /issues`, `GET /issues/{id}`, `PATCH /issues/{id}` | Filter, inspect and update issue workflow |
| `GET /overview` | Time-bounded aggregates scoped to a permitted project |
| `GET/POST/PATCH /alerts/rules`, `GET /alerts/history`, `POST /alerts/history/{id}/acknowledge` | Error count rules, trigger and delivery history, acknowledgement |

Log query defaults to 1 hour, allows at most 30 days, and caps `limit` at 200. Ordering is `timestamp DESC, id DESC`. An opaque cursor encodes both fields and the filter hash; changing filters invalidates it. Exports stream the same scoped query with a separate row cap and audit entry. Search and export enforce server-side query timeouts.

The broader endpoint inventory in `KESTREL.md` is the product target. Routes are added only when their backing behavior exists.

