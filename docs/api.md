# KESTREL API reference (v1)

The query API is available at `http://127.0.0.1:18080/api/v1` and ingestion at `http://127.0.0.1:18081/api/v1` with the default local Compose ports. All request and response bodies use JSON. The frontend proxies query routes under `/api` and stores session tokens in HTTP-only cookies.

## Authentication and response shape

Query routes require `Authorization: Bearer <accessToken>`. Ingestion routes require `Authorization: Kestrel <projectKey>`. The project key determines tenant scope; ingestion bodies never select a project or organization. Access tokens expire after 15 minutes. Refresh tokens rotate on each use and expire after 30 days.

Most success responses use `{ "data": ..., "requestId": "..." }`. List responses that support a cursor also include `"page": { "nextCursor": null }`. The response header `X-Request-ID` carries the same request ID. A `204` response has no body. Errors use:

```json
{"error":{"code":"INVALID_REQUEST","message":"Invalid request","details":[]},"requestId":"..."}
```

`400` means invalid input, `401` missing or invalid credentials, `403` insufficient membership, `404` a scoped resource is absent, `409` a uniqueness conflict, `413` a payload is too large, `429` a rate limit, and `503` an unavailable ingestion queue or telemetry store. `429` includes `Retry-After`.

## Accounts and project management

| Method and path | Body or query | Access |
|---|---|---|
| `POST /auth/register` | `{email,password,displayName,organizationName,organizationSlug}` | Public; returns user, organization, access and refresh tokens |
| `POST /auth/login` | `{email,password}` | Public; returns session tokens |
| `POST /auth/refresh` | `{refreshToken}` | Public; rotates the refresh token |
| `POST /auth/logout` | `{refreshToken}` | Bearer token; revokes its token family |
| `GET /organizations` | — | Bearer token; membership-filtered organizations |
| `GET /organizations/{organizationId}/projects` | — | Organization member |
| `POST /organizations/{organizationId}/projects` | `{slug,name}` | Owner or admin; creates development, staging and production environments |
| `GET /projects/{projectId}/keys` | — | Owner or admin |
| `POST /projects/{projectId}/keys` | `{name}` | Owner or admin; plaintext key is returned once |
| `POST /projects/{projectId}/keys/{keyId}/rotate` | — | Owner or admin; old key has a five-minute grace period |

Slugs use lowercase letters, numbers and internal hyphens, for example `checkout-api`. New project keys have `ingest:logs` and `ingest:events` scopes. Store the plaintext key in application secrets; the dashboard cannot retrieve it later.

## Log ingestion and search

`POST /ingest/logs` accepts 1–500 events and returns `202` after append to the Redis stream. Each event requires `id` (UUID), `timestamp` (RFC 3339), `environment`, `service`, `level` and `message`. Optional fields are `traceId`, `spanId`, `requestId`, `userId`, `attributes` and `resource`. Levels are `TRACE`, `DEBUG`, `INFO`, `WARN`, `ERROR`, `FATAL`. The body limit is 1 MiB, an event limit 64 KiB, and a message limit 16 KiB. The whole batch is rejected if any event is invalid. See [the telemetry contract](contracts.md) for a complete example and scrubbing rules.

`GET /logs` requires `projectId`. Optional filters are `from`, `to`, `environment`, `service`, `level`, `text`, `traceId`, `requestId`, `userId`, `cursor` and `limit` (1–200). The default range is one hour and the maximum range is 30 days. Results are ordered newest first. Pass `page.nextCursor` with the same filters to read the next page. `GET /logs/{id}?projectId=...` returns one scoped log.

## Error ingestion and issues

`POST /ingest/events` accepts 1–100 error events and returns `202` after queue append. Each event requires `id`, `timestamp`, `environment`, `service`, and `exception` containing `type`, `message`, and `frames`. A frame contains `file`, `function`, and optional `line`, `column`, `inApp`. Optional event fields are `traceId`, `userId`, `release`, and `attributes`. An event ID is counted once; a new occurrence of a resolved issue reopens it as `ONGOING`.

| Method and path | Body or query | Access |
|---|---|---|
| `GET /issues` | `projectId` required; optional `status`, `limit` (1–200) | Organization member |
| `GET /issues/{id}` | `projectId` required | Organization member; includes 20 recent occurrences, 100 comments and 100 history entries |
| `PATCH /issues/{id}` | `projectId`; `{status}` | Owner, admin or member |
| `PATCH /issues/{id}/severity` | `projectId`; `{severity}` | Owner, admin or member |
| `GET /issues/assignees` | `projectId` | Organization member |
| `PUT /issues/{id}/assignment` | `projectId`; `{userId}` | Owner, admin or member |
| `DELETE /issues/{id}/assignment` | `projectId` | Owner, admin or member |
| `POST /issues/{id}/comments` | `projectId`; `{body}` (1–10,000 characters) | Owner, admin or member |

Statuses are `NEW`, `ONGOING`, `RESOLVED`, `IGNORED`. Severities are `CRITICAL`, `HIGH`, `MEDIUM`, `LOW`. The assignee must be an editor in the same organization. Issue lists currently return the first page only; the `nextCursor` field is `null`.

## Overview and alerts

`GET /overview?projectId=...` returns log and error counts, affected error users, unresolved and critical issues, a volume trend, and five recent issues. Optional `from`, `to`, `environment`, `service` filters apply. The default range is 24 hours and the maximum is 30 days.

| Method and path | Body or query | Access |
|---|---|---|
| `GET /alerts/rules` | `projectId` | Organization member |
| `POST /alerts/rules` | `projectId`; `{name,threshold,windowMinutes,cooldownSeconds,telegramChatId,enabled}` | Owner or admin |
| `PATCH /alerts/rules/{id}` | `projectId`; full rule body | Owner or admin |
| `GET /alerts/history` | `projectId` | Organization member; latest 100 triggers and delivery states |
| `POST /alerts/history/{id}/acknowledge` | `projectId` | Owner, admin or member |

The current rule condition is error count in a rolling window: threshold 1–100,000, window 1–60 minutes, cooldown 0–86,400 seconds. `telegramChatId` is a numeric chat ID. The bot token is server configuration and never sent in an API body. Delivery retries up to three times. See [deployment](deployment.md) for configuration.

## Operational endpoints

`GET /actuator/health/liveness` checks process state. `GET /actuator/health/readiness` checks PostgreSQL and Redis on ingestion; query and worker processes also check ClickHouse. Only `health` and `info` Actuator endpoints are exposed. These endpoints do not return credentials or detailed dependency data.
