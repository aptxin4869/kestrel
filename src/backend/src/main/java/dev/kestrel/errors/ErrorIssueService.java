package dev.kestrel.errors;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.kestrel.identity.ApiException;
import java.sql.Timestamp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ErrorIssueService {
    private final JdbcTemplate db;
    private final ObjectMapper mapper;

    public ErrorIssueService(JdbcTemplate db, ObjectMapper mapper) { this.db = db; this.mapper = mapper; }

    @Transactional
    public UUID record(ErrorContracts.Stored event) {
        List<UUID> previous = db.query("SELECT issue_id FROM processed_error_events WHERE project_id = ? AND event_id = ?",
                (rs, n) -> rs.getObject(1, UUID.class), event.projectId(), event.id());
        if (!previous.isEmpty()) return previous.getFirst();
        List<Map<String, Object>> existing = db.query("SELECT id, status FROM issues WHERE project_id = ? "
                + "AND environment = ? AND fingerprint = ?", (rs, n) -> Map.of("id", rs.getObject("id", UUID.class),
                "status", rs.getString("status")), event.projectId(), event.environment(), event.fingerprint());
        UUID candidate = UUID.randomUUID();
        String title = event.exceptionType() + ": " + event.message();
        if (title.length() > 500) title = title.substring(0, 500);
        List<UUID> ids = db.query("INSERT INTO issues (id, organization_id, project_id, environment, fingerprint, title, "
                + "exception_type, occurrence_count, first_seen_at, last_seen_at) VALUES (?, ?, ?, ?, ?, ?, ?, 1, ?, ?) "
                + "ON CONFLICT (project_id, environment, fingerprint) DO UPDATE SET occurrence_count = issues.occurrence_count + 1, "
                + "first_seen_at = LEAST(issues.first_seen_at, EXCLUDED.first_seen_at), "
                + "last_seen_at = GREATEST(issues.last_seen_at, EXCLUDED.last_seen_at), "
                + "status = CASE WHEN issues.status = 'RESOLVED' THEN 'ONGOING' ELSE issues.status END, "
                + "resolved_at = CASE WHEN issues.status = 'RESOLVED' THEN NULL ELSE issues.resolved_at END "
                + "RETURNING id", (rs, n) -> rs.getObject(1, UUID.class), candidate, event.organizationId(),
                event.projectId(), event.environment(), event.fingerprint(), title, event.exceptionType(),
                Timestamp.from(event.timestamp()), Timestamp.from(event.timestamp()));
        UUID issueId = ids.getFirst();
        if (!existing.isEmpty() && "RESOLVED".equals(existing.getFirst().get("status"))) {
            db.update("INSERT INTO issue_history (id, issue_id, organization_id, action, before_json, after_json) "
                    + "VALUES (?, ?, ?, 'issue.regressed', '{\"status\":\"RESOLVED\"}'::jsonb, '{\"status\":\"ONGOING\"}'::jsonb)",
                    UUID.randomUUID(), issueId, event.organizationId());
        }
        try {
            db.update("INSERT INTO processed_error_events (organization_id, project_id, event_id, issue_id, payload_json) "
                    + "VALUES (?, ?, ?, ?, ?::jsonb)", event.organizationId(), event.projectId(), event.id(), issueId,
                    mapper.writeValueAsString(event));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Unable to serialize validated error event", exception);
        }
        return issueId;
    }

    public boolean stored(ErrorContracts.Stored event) {
        List<Boolean> rows = db.query("SELECT stored_at IS NOT NULL FROM processed_error_events WHERE project_id = ? AND event_id = ?",
                (rs, n) -> rs.getBoolean(1), event.projectId(), event.id());
        return !rows.isEmpty() && rows.getFirst();
    }

    public void markStored(ErrorContracts.Stored event) {
        db.update("UPDATE processed_error_events SET stored_at = now() WHERE project_id = ? AND event_id = ?",
                event.projectId(), event.id());
    }

    public List<Map<String, Object>> list(UUID orgId, UUID projectId, String status, int limit) {
        String sql = "SELECT id, environment, fingerprint, title, exception_type, status, severity, occurrence_count, "
                + "first_seen_at, last_seen_at FROM issues WHERE organization_id = ? AND project_id = ?"
                + (status == null ? "" : " AND status = ?") + " ORDER BY last_seen_at DESC, id DESC LIMIT ?";
        Object[] args = status == null ? new Object[]{orgId, projectId, limit} : new Object[]{orgId, projectId, status, limit};
        return db.query(sql, (rs, n) -> row(rs), args);
    }

    public Map<String, Object> detail(UUID orgId, UUID projectId, UUID issueId) {
        List<Map<String, Object>> rows = db.query("SELECT id, environment, fingerprint, title, exception_type, status, "
                + "severity, occurrence_count, first_seen_at, last_seen_at FROM issues WHERE organization_id = ? "
                + "AND project_id = ? AND id = ?", (rs, n) -> row(rs), orgId, projectId, issueId);
        if (rows.isEmpty()) throw new ApiException(HttpStatus.NOT_FOUND, "ISSUE_NOT_FOUND", "Issue not found");
        Map<String, Object> result = new LinkedHashMap<>(rows.getFirst());
        result.put("occurrences", db.query("SELECT event_id, processed_at, payload_json FROM processed_error_events WHERE organization_id = ? "
                + "AND project_id = ? AND issue_id = ? ORDER BY processed_at DESC LIMIT 20", (rs, n) -> {
                    Map<String, Object> occurrence = new LinkedHashMap<>();
                    occurrence.put("id", rs.getObject("event_id", UUID.class));
                    occurrence.put("timestamp", rs.getTimestamp("processed_at").toInstant());
                    try {
                        occurrence.put("event", mapper.readTree(rs.getString("payload_json")));
                    } catch (JsonProcessingException exception) {
                        throw new IllegalStateException("Stored error event is invalid", exception);
                    }
                    return occurrence;
                },
                orgId, projectId, issueId));
        result.put("affectedUsers", db.queryForObject("SELECT count(DISTINCT NULLIF(payload_json->>'userId', '')) "
                + "FROM processed_error_events WHERE organization_id = ? AND project_id = ? AND issue_id = ?",
                Long.class, orgId, projectId, issueId));
        List<Map<String, Object>> assignments = db.query("SELECT m.user_id, u.display_name FROM issue_assignments m "
                + "JOIN users u ON u.id = m.user_id WHERE m.organization_id = ? AND m.issue_id = ?",
                (rs, n) -> Map.of("userId", rs.getObject("user_id", UUID.class),
                        "displayName", rs.getString("display_name")), orgId, issueId);
        result.put("assignee", assignments.isEmpty() ? null : assignments.getFirst());
        result.put("comments", db.query("SELECT c.id, c.body, c.created_at, c.author_id, u.display_name "
                + "FROM issue_comments c JOIN users u ON u.id = c.author_id WHERE c.organization_id = ? AND c.issue_id = ? "
                + "ORDER BY c.created_at DESC LIMIT 100", (rs, n) -> Map.of(
                        "id", rs.getObject("id", UUID.class), "body", rs.getString("body"),
                        "createdAt", rs.getTimestamp("created_at").toInstant(),
                        "authorId", rs.getObject("author_id", UUID.class), "authorName", rs.getString("display_name")),
                orgId, issueId));
        result.put("history", db.query("SELECT h.action, h.before_json, h.after_json, h.created_at, h.actor_id, "
                + "u.display_name FROM issue_history h LEFT JOIN users u ON u.id = h.actor_id "
                + "WHERE h.organization_id = ? AND h.issue_id = ? ORDER BY h.created_at DESC LIMIT 100", (rs, n) -> {
                    Map<String, Object> history = new LinkedHashMap<>();
                    history.put("action", rs.getString("action"));
                    history.put("before", json(rs.getString("before_json")));
                    history.put("after", json(rs.getString("after_json")));
                    history.put("createdAt", rs.getTimestamp("created_at").toInstant());
                    history.put("actorId", rs.getObject("actor_id", UUID.class));
                    history.put("actorName", rs.getString("display_name"));
                    return history;
                }, orgId, issueId));
        return result;
    }

    public List<Map<String, Object>> assignees(UUID orgId) {
        return db.query("SELECT m.user_id, u.display_name FROM memberships m JOIN users u ON u.id = m.user_id "
                + "WHERE m.organization_id = ? AND m.role IN ('OWNER', 'ADMIN', 'MEMBER') ORDER BY u.display_name",
                (rs, n) -> Map.of("userId", rs.getObject("user_id", UUID.class),
                        "displayName", rs.getString("display_name")), orgId);
    }

    @Transactional
    public Map<String, Object> status(UUID orgId, UUID projectId, UUID issueId, String status, UUID actorId) {
        Map<String, Object> before = detail(orgId, projectId, issueId);
        if (status.equals(before.get("status"))) return before;
        db.update("UPDATE issues SET status = ?, resolved_at = CASE WHEN ? = 'RESOLVED' THEN now() ELSE NULL END "
                + "WHERE organization_id = ? AND project_id = ? AND id = ?", status, status, orgId, projectId, issueId);
        db.update("INSERT INTO issue_history (id, issue_id, organization_id, actor_id, action, before_json, after_json) "
                + "VALUES (?, ?, ?, ?, 'status.changed', jsonb_build_object('status', ?), jsonb_build_object('status', ?))",
                UUID.randomUUID(), issueId, orgId, actorId, before.get("status"), status);
        return detail(orgId, projectId, issueId);
    }

    @Transactional
    public Map<String, Object> severity(UUID orgId, UUID projectId, UUID issueId, String severity, UUID actorId) {
        Map<String, Object> before = detail(orgId, projectId, issueId);
        if (severity.equals(before.get("severity"))) return before;
        db.update("UPDATE issues SET severity = ? WHERE organization_id = ? AND project_id = ? AND id = ?",
                severity, orgId, projectId, issueId);
        db.update("INSERT INTO issue_history (id, issue_id, organization_id, actor_id, action, before_json, after_json) "
                + "VALUES (?, ?, ?, ?, 'severity.changed', jsonb_build_object('severity', ?), jsonb_build_object('severity', ?))",
                UUID.randomUUID(), issueId, orgId, actorId, before.get("severity"), severity);
        return detail(orgId, projectId, issueId);
    }

    @Transactional
    public Map<String, Object> assign(UUID orgId, UUID projectId, UUID issueId, UUID assigneeId, UUID actorId) {
        Map<String, Object> before = detail(orgId, projectId, issueId);
        if (assigneeId != null) {
            List<String> roles = db.query("SELECT role FROM memberships WHERE organization_id = ? AND user_id = ?",
                    (rs, n) -> rs.getString(1), orgId, assigneeId);
            if (roles.isEmpty() || "VIEWER".equals(roles.getFirst()))
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ASSIGNEE", "Assignee must be an organization editor");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> old = (Map<String, Object>) before.get("assignee");
        UUID oldId = old == null ? null : (UUID) old.get("userId");
        if (java.util.Objects.equals(oldId, assigneeId)) return before;
        if (assigneeId == null) {
            db.update("DELETE FROM issue_assignments WHERE organization_id = ? AND issue_id = ?", orgId, issueId);
        } else {
            db.update("INSERT INTO issue_assignments (issue_id, organization_id, user_id) VALUES (?, ?, ?) "
                    + "ON CONFLICT (issue_id) DO UPDATE SET user_id = EXCLUDED.user_id, assigned_at = now()",
                    issueId, orgId, assigneeId);
        }
        db.update("INSERT INTO issue_history (id, issue_id, organization_id, actor_id, action, before_json, after_json) "
                + "VALUES (?, ?, ?, ?, 'assignment.changed', jsonb_build_object('userId', ?::text), "
                + "jsonb_build_object('userId', ?::text))", UUID.randomUUID(), issueId, orgId, actorId,
                oldId, assigneeId);
        return detail(orgId, projectId, issueId);
    }

    @Transactional
    public Map<String, Object> comment(UUID orgId, UUID projectId, UUID issueId, UUID actorId, String body) {
        detail(orgId, projectId, issueId);
        UUID commentId = UUID.randomUUID();
        db.update("INSERT INTO issue_comments (id, issue_id, organization_id, author_id, body) VALUES (?, ?, ?, ?, ?)",
                commentId, issueId, orgId, actorId, body);
        db.update("INSERT INTO issue_history (id, issue_id, organization_id, actor_id, action, after_json) "
                + "VALUES (?, ?, ?, ?, 'comment.created', jsonb_build_object('commentId', ?::text))",
                UUID.randomUUID(), issueId, orgId, actorId, commentId);
        return detail(orgId, projectId, issueId);
    }

    private Object json(String raw) {
        if (raw == null) return null;
        try { return mapper.readTree(raw); }
        catch (JsonProcessingException exception) { throw new IllegalStateException("Stored issue history is invalid", exception); }
    }

    private static Map<String, Object> row(java.sql.ResultSet rs) throws java.sql.SQLException {
        return Map.of("id", rs.getObject("id", UUID.class), "environment", rs.getString("environment"),
                "fingerprint", rs.getString("fingerprint"), "title", rs.getString("title"),
                "exceptionType", rs.getString("exception_type"), "status", rs.getString("status"),
                "severity", rs.getString("severity"), "occurrenceCount", rs.getLong("occurrence_count"),
                "firstSeenAt", rs.getTimestamp("first_seen_at").toInstant(),
                "lastSeenAt", rs.getTimestamp("last_seen_at").toInstant());
    }
}
