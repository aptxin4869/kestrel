package dev.kestrel.overview;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class OverviewService {
    private final JdbcTemplate db;
    private final ClickHouseOverviewStore telemetry;

    public OverviewService(JdbcTemplate db, ClickHouseOverviewStore telemetry) {
        this.db = db;
        this.telemetry = telemetry;
    }

    public Overview summarize(UUID orgId, UUID projectId, Instant from, Instant to,
            String environment, String service) {
        String predicate = "organization_id = ? AND project_id = ? AND last_seen_at >= ? AND last_seen_at < ?";
        if (environment != null) predicate += " AND environment = ?";
        if (service != null) predicate += " AND EXISTS (SELECT 1 FROM processed_error_events e WHERE e.issue_id = issues.id "
                + "AND e.organization_id = issues.organization_id AND e.payload_json->>'service' = ?)";
        Object[] args = environment == null && service == null
                ? new Object[]{orgId, projectId, Timestamp.from(from), Timestamp.from(to)}
                : environment != null && service == null
                ? new Object[]{orgId, projectId, Timestamp.from(from), Timestamp.from(to), environment}
                : environment == null
                ? new Object[]{orgId, projectId, Timestamp.from(from), Timestamp.from(to), service}
                : new Object[]{orgId, projectId, Timestamp.from(from), Timestamp.from(to), environment, service};
        IssueCounts counts = db.queryForObject("SELECT count(*) FILTER (WHERE status NOT IN ('RESOLVED', 'IGNORED')) AS unresolved, "
                + "count(*) FILTER (WHERE severity = 'CRITICAL' AND status NOT IN ('RESOLVED', 'IGNORED')) AS critical "
                + "FROM issues WHERE " + predicate, (rs, n) -> new IssueCounts(rs.getLong("unresolved"),
                rs.getLong("critical")), args);
        List<RecentIssue> recent = db.query("SELECT id, title, status, severity, environment, occurrence_count, last_seen_at "
                + "FROM issues WHERE " + predicate + " ORDER BY last_seen_at DESC LIMIT 5", (rs, n) ->
                new RecentIssue(rs.getObject("id", UUID.class), rs.getString("title"), rs.getString("status"),
                        rs.getString("severity"), rs.getString("environment"), rs.getLong("occurrence_count"),
                        rs.getTimestamp("last_seen_at").toInstant()), args);
        return new Overview(from, to, telemetry.summarize(orgId, projectId, from, to, environment, service),
                counts, telemetry.trend(orgId, projectId, from, to, environment, service), recent);
    }

    public record Overview(Instant from, Instant to, ClickHouseOverviewStore.Metrics metrics,
            IssueCounts issues, List<ClickHouseOverviewStore.Bucket> trend, List<RecentIssue> recentIssues) {}
    public record IssueCounts(long unresolved, long critical) {}
    public record RecentIssue(UUID id, String title, String status, String severity, String environment,
            long occurrenceCount, Instant lastSeenAt) {}
}
