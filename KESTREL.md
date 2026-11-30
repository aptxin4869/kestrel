# PROJECT KESTREL
## Application Observability & Log Management Platform

You are a senior software architect, product designer, backend engineer, frontend engineer, and DevOps engineer.

Your mission is to design and build KESTREL, a modern, scalable, production-oriented observability platform inspired by Sentry, Datadog, and Grafana.

KESTREL must have its own product identity, architecture, and design system.

Do not copy the branding or exact interface of existing products.

PRODUCT NAME: KESTREL

PRODUCT CATEGORY: Application Observability Platform

TAGLINE: Every Signal Matters.

CORE PHILOSOPHY:
Kestrel is inspired by the Kestrel falcon, a bird known for hovering while observing its surroundings with precision.

The product represents:
- Continuous observation.
- Precision.
- Fast detection.
- Intelligence.
- Reliability.
- Proactive monitoring.

==================================================
1. PRODUCT VISION
==================================================

Build a centralized platform that allows engineering teams to monitor, investigate, analyze, and resolve application and infrastructure problems.

KESTREL must provide:

1. Centralized log management.
2. Application error tracking.
3. Exception monitoring.
4. Stack trace analysis.
5. Application Performance Monitoring.
6. Distributed tracing.
7. Application metrics.
8. Infrastructure monitoring.
9. Release monitoring.
10. Alert management.
11. Incident management.
12. AI-assisted root cause analysis.

The platform must support multiple organizations, projects, environments, services, and teams.

The architecture must support future expansion into a full enterprise observability platform.

==================================================
2. TECHNOLOGY STACK
==================================================

Frontend:
- Next.js
- TypeScript
- Tailwind CSS
- Shadcn/UI
- Recharts
- TanStack Query
- Zustand

Backend:
- Java 21+
- Spring Boot
- Spring Security
- Spring Data JPA
- Hibernate
- REST API
- WebSocket

Databases:
- PostgreSQL: application metadata and transactional data.
- ClickHouse: logs, events, traces, metrics, and analytical queries.
- Redis: caching, rate limiting, temporary buffering, and coordination.

Telemetry:
- OpenTelemetry.
- OTLP over HTTP.
- OTLP over gRPC.
- OpenTelemetry Collector compatibility.

Infrastructure:
- Docker.
- Docker Compose.
- NGINX or Caddy.
- GitLab CI/CD.

Infrastructure Agent:
- Go.

==================================================
3. SYSTEM ARCHITECTURE
==================================================

Start with a modular monolith architecture.

Keep business domains isolated using clear module boundaries.

Do not introduce unnecessary microservices during MVP development.

Create these logical modules:

- Identity and Authentication.
- Organization Management.
- Project Management.
- Telemetry Ingestion.
- Event Processing.
- Error Tracking.
- Log Management.
- Performance Monitoring.
- Distributed Tracing.
- Metrics Management.
- Release Management.
- Alert Engine.
- Notification Management.
- Infrastructure Monitoring.
- Integration Management.
- AI Analysis.

Separate telemetry ingestion workloads from dashboard query workloads.

The ingestion pipeline must be asynchronous and resilient.

Implement batching, validation, retries, backpressure, and controlled failure handling.

The observability platform must not become unavailable when a monitored application experiences an error spike.

==================================================
4. APPLICATION MODULES
==================================================

A. ORGANIZATION AND PROJECT MANAGEMENT

Features:
- Multi-organization support.
- Project management.
- Environment management.
- Team management.
- Member invitations.
- Role-based access control.
- Project API keys.
- DSN configuration.
- Key rotation.
- Project settings.
- Retention configuration.

Environment types:
- Development.
- Staging.
- Production.

B. OVERVIEW DASHBOARD

Display:
- Total events.
- Total errors.
- Unresolved issues.
- Critical issues.
- Affected users.
- Error rate.
- Request throughput.
- Average response time.
- P50, P95, P99 latency.
- Application health.
- Server health.
- Recent incidents.
- Recent deployments.
- Recent alerts.

Provide filters:
- Organization.
- Project.
- Environment.
- Service.
- Date range.

C. ERROR TRACKING

Implement:
- Automatic exception capture.
- Manual exception reporting.
- Error grouping.
- Fingerprinting.
- Deduplication.
- Stack traces.
- Error severity.
- Issue assignment.
- Issue comments.
- Issue history.
- Occurrence counting.
- Affected user counting.
- First seen and last seen.
- Regression detection.

Issue statuses:
- New.
- Ongoing.
- Resolved.
- Ignored.

Severity:
- Critical.
- High.
- Medium.
- Low.

D. ISSUE INVESTIGATION

Each issue detail must contain:

- Error title.
- Exception type.
- Error message.
- Stack trace.
- File and line number.
- Occurrence timeline.
- Affected users.
- Request URL.
- HTTP method.
- HTTP status.
- User context.
- Browser/device context.
- Environment.
- Release version.
- Breadcrumbs.
- Related logs.
- Related traces.
- GitLab commit information.

Allow developers to:
- Assign issues.
- Change severity.
- Resolve issues.
- Ignore issues.
- Reopen issues.
- Add comments.
- View occurrence history.

E. LOG EXPLORER

Build a professional log management interface.

Features:
- Real-time log streaming.
- Full-text search.
- Structured JSON viewer.
- Log level filters.
- Project filters.
- Environment filters.
- Service filters.
- Date range filtering.
- Trace ID filtering.
- Request ID filtering.
- User ID filtering.
- Custom tags.
- Saved queries.
- Expandable log details.
- Copy log.
- Export JSON and CSV.

Log levels:
TRACE, DEBUG, INFO, WARN, ERROR, FATAL.

Support high-volume log ingestion and efficient time-based querying.

F. APPLICATION PERFORMANCE MONITORING

Implement:
- Request throughput.
- Request duration.
- Average latency.
- P50.
- P75.
- P95.
- P99.
- Error rate.
- Slow endpoints.
- Database query duration.
- External API duration.
- Service performance comparison.

G. DISTRIBUTED TRACING

Implement:
- Trace ID.
- Span ID.
- Parent span ID.
- Service name.
- Operation name.
- Span duration.
- Span status.
- Trace waterfall.
- Service dependency map.
- Failed span identification.

Support OpenTelemetry-compatible traces.

H. METRICS

Support:
- Counter.
- Gauge.
- Histogram.
- Custom metrics.
- Request count.
- Error count.
- Queue size.
- Database connections.
- Cache hit/miss.

I. RELEASE MANAGEMENT

Implement:
- Release version.
- Deployment history.
- Commit SHA.
- GitLab integration.
- Release timeline.
- Errors per release.
- Regression detection.
- Release comparison.
- Deployment impact analysis.

J. ALERT MANAGEMENT

Support configurable alert conditions:

- Error spike.
- High error rate.
- Critical issue.
- High latency.
- Service unavailable.
- CPU threshold.
- Memory threshold.
- Disk threshold.
- New regression.
- Cron failure.

Notification channels:
- Telegram.
- Email.
- Webhook.

Features:
- Alert cooldown.
- Alert history.
- Notification delivery status.
- Acknowledgement.
- Escalation.

K. INFRASTRUCTURE MONITORING

Develop a lightweight Go-based monitoring agent.

Monitor:
- CPU usage.
- RAM usage.
- Disk usage.
- Disk I/O.
- Network traffic.
- Load average.
- Server availability.
- Docker containers.
- Container CPU.
- Container memory.
- Container restart count.

Agent requirements:
- Lightweight.
- Secure authentication.
- Configurable collection interval.
- Batch transmission.
- Automatic retry.
- Offline buffering.
- Agent health monitoring.

L. UPTIME AND CRON MONITORING

Implement:
- HTTP uptime checks.
- Response time monitoring.
- HTTP status validation.
- SSL certificate expiration.
- Scheduled job heartbeat.
- Missed job detection.
- Job duration.
- Availability history.

M. GITLAB INTEGRATION

Integrate with GitLab to retrieve:
- Projects.
- Repositories.
- Commits.
- Merge requests.
- Pipeline status.
- Deployment information.

Connect issues with relevant releases, commits, and deployments.

N. AI ROOT CAUSE ANALYSIS

Build an extensible AI analysis module.

Capabilities:
- Error summarization.
- Stack trace explanation.
- Related log analysis.
- Trace correlation.
- Root cause hypotheses.
- Suggested debugging steps.
- Incident summaries.
- Postmortem generation.

AI must distinguish facts from hypotheses.

Never claim a suggested fix has been verified unless actual test evidence exists.

==================================================
5. DESIGN SYSTEM AND BRAND IDENTITY
==================================================

Brand:
KESTREL

Tagline:
Every Signal Matters.

Design inspiration:
- Sentry.
- Linear.
- Datadog.
- Grafana.

Create an original design language.

Visual identity:
- Dark navy primary background.
- Electric cyan accent.
- Slate and neutral secondary colors.
- Minimalist geometric Kestrel Falcon logo.
- Precise and technical typography.
- Compact information-dense layouts.
- Clear data visualization.
- Professional enterprise appearance.

Avoid:
- Excessive gradients.
- Oversized cards.
- Unnecessary animations.
- Generic admin dashboard templates.
- Excessive decorative elements.

The interface must feel like a commercial-grade observability product.

==================================================
6. MAIN NAVIGATION
==================================================

OVERVIEW
- Dashboard.

APPLICATION
- Issues.
- Logs.
- Traces.
- Performance.
- Metrics.
- Releases.

INFRASTRUCTURE
- Servers.
- Containers.
- Uptime.
- Cron Monitoring.

OPERATIONS
- Alerts.
- Incidents.
- Integrations.

MANAGEMENT
- Organizations.
- Projects.
- Teams.
- Settings.

==================================================
7. DATABASE DESIGN
==================================================

PostgreSQL entities:

- organizations.
- users.
- memberships.
- teams.
- projects.
- environments.
- api_keys.
- releases.
- issues.
- issue_assignments.
- issue_comments.
- alert_rules.
- alert_history.
- integrations.
- servers.
- agents.
- uptime_checks.
- cron_monitors.
- audit_logs.

ClickHouse tables:

- logs.
- error_events.
- transactions.
- traces.
- spans.
- metrics.

Define:
- Primary keys.
- Foreign keys where applicable.
- Indexing strategy.
- Partitioning strategy.
- TTL.
- Retention.
- Tenant isolation.

Optimize the telemetry schema for high-volume ingestion and analytical queries.

==================================================
8. API DESIGN
==================================================

Create versioned REST APIs.

Telemetry ingestion:

POST /api/v1/ingest/logs
POST /api/v1/ingest/events
POST /api/v1/ingest/traces
POST /api/v1/ingest/metrics

Issues:

GET /api/v1/issues
GET /api/v1/issues/{id}
PATCH /api/v1/issues/{id}

Logs:

GET /api/v1/logs
GET /api/v1/logs/{id}

Tracing:

GET /api/v1/traces
GET /api/v1/traces/{traceId}

Performance:

GET /api/v1/performance
GET /api/v1/transactions

Infrastructure:

GET /api/v1/servers
GET /api/v1/servers/{id}/metrics

Alerts:

GET /api/v1/alerts
POST /api/v1/alerts
PATCH /api/v1/alerts/{id}

Include:
- OpenAPI documentation.
- Request validation.
- Consistent response structure.
- Pagination.
- Filtering.
- Sorting.
- Error handling.

==================================================
9. SECURITY
==================================================

Implement:
- JWT authentication.
- Refresh token rotation.
- RBAC.
- API key authentication.
- API key rotation.
- Rate limiting.
- Payload size limits.
- Tenant isolation.
- PII scrubbing.
- Sensitive data masking.
- Audit logs.
- HTTPS.
- Secure secret management.

Never store passwords, tokens, cookies, or authorization headers in telemetry by default.

==================================================
10. DEVELOPMENT ROADMAP
==================================================

PHASE 1: FOUNDATION AND MVP

- Repository setup.
- Architecture.
- Authentication.
- Organization management.
- Project management.
- Environment management.
- API key and DSN.
- Ingestion API.
- Event processing.
- Error tracking.
- Issue grouping.
- Stack trace.
- Log explorer.
- Dashboard.
- Node.js SDK.
- Java SDK.
- PHP/Laravel SDK.
- Telegram notification.

PHASE 2: OBSERVABILITY

- OpenTelemetry integration.
- Distributed tracing.
- APM.
- Metrics.
- Release management.
- GitLab integration.
- Alert rules.

PHASE 3: INFRASTRUCTURE

- Go monitoring agent.
- Server monitoring.
- Docker monitoring.
- Uptime monitoring.
- Cron monitoring.
- Incident management.

PHASE 4: INTELLIGENCE

- AI root cause analysis.
- AI log assistant.
- AI incident summarization.
- Debugging recommendations.

==================================================
11. ENGINEERING REQUIREMENTS
==================================================

Follow:
- Clean architecture.
- SOLID principles.
- Modular design.
- Domain-driven design where useful.
- DTO-based API contracts.
- Database migrations.
- Unit tests.
- Integration tests.
- API documentation.
- Docker deployment.
- Health checks.
- Structured logging.
- CI/CD automation.

Do not generate non-functional UI components.

Do not replace backend functionality with hardcoded mock data.

Use mock data only for explicitly identified prototyping environments.

All features must be implemented end-to-end.

==================================================
12. INITIAL EXECUTION INSTRUCTIONS
==================================================

Do not implement the entire platform immediately.

First:

1. Analyze the complete requirements.
2. Design system architecture.
3. Define module boundaries.
4. Design database schemas.
5. Define telemetry event contracts.
6. Design API contracts.
7. Define repository structure.
8. Prepare Docker infrastructure.
9. Prepare development roadmap.
10. Identify technical risks.

Then implement PHASE 1 only.

For each feature:
- Implement backend.
- Implement database changes.
- Implement frontend.
- Add validation.
- Add automated tests.
- Verify integration.
- Document implementation.

Build working vertical slices.

Do not move to the next milestone until acceptance tests pass.

FINAL OBJECTIVE:

Deliver KESTREL as a reliable, scalable, secure, and production-oriented observability platform that can receive real telemetry from applications, correlate logs with errors and traces, monitor infrastructure, and help engineering teams resolve production problems.

KESTREL — EVERY SIGNAL MATTERS.