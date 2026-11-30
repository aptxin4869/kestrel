package dev.kestrel.alerts;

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
public class AlertService {
    private final JdbcTemplate db;

    public AlertService(JdbcTemplate db) { this.db = db; }

    public List<Map<String, Object>> rules(UUID orgId, UUID projectId) {
        return db.query("SELECT id, name, condition_json->>'type' AS type, (condition_json->>'threshold')::integer AS threshold, "
                + "(condition_json->>'windowMinutes')::integer AS window_minutes, condition_json->>'telegramChatId' AS chat_id, "
                + "cooldown_seconds, enabled, created_at FROM alert_rules WHERE organization_id = ? AND project_id = ? "
                + "ORDER BY created_at DESC", (rs, n) -> rule(rs), orgId, projectId);
    }

    @Transactional
    public Map<String, Object> create(UUID orgId, UUID projectId, UUID actorId, AlertController.RuleInput input) {
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO alert_rules (id, organization_id, project_id, name, condition_json, cooldown_seconds, enabled) "
                + "VALUES (?, ?, ?, ?, jsonb_build_object('type', 'ERROR_COUNT', 'threshold', ?::integer, "
                + "'windowMinutes', ?::integer, 'telegramChatId', ?::text), ?, ?)", id, orgId, projectId,
                input.name().trim(), input.threshold(), input.windowMinutes(), input.telegramChatId(),
                input.cooldownSeconds(), input.enabled());
        audit(orgId, actorId, "alert_rule.created", id);
        return rules(orgId, projectId).stream().filter(rule -> id.equals(rule.get("id"))).findFirst().orElseThrow();
    }

    @Transactional
    public Map<String, Object> update(UUID orgId, UUID projectId, UUID ruleId, UUID actorId,
            AlertController.RuleInput input) {
        int updated = db.update("UPDATE alert_rules SET name = ?, condition_json = jsonb_build_object('type', 'ERROR_COUNT', "
                + "'threshold', ?::integer, 'windowMinutes', ?::integer, 'telegramChatId', ?::text), "
                + "cooldown_seconds = ?, enabled = ? WHERE id = ? AND organization_id = ? AND project_id = ?",
                input.name().trim(), input.threshold(), input.windowMinutes(), input.telegramChatId(),
                input.cooldownSeconds(), input.enabled(), ruleId, orgId, projectId);
        if (updated == 0) throw new ApiException(HttpStatus.NOT_FOUND, "ALERT_RULE_NOT_FOUND", "Alert rule not found");
        audit(orgId, actorId, "alert_rule.updated", ruleId);
        return rules(orgId, projectId).stream().filter(rule -> ruleId.equals(rule.get("id"))).findFirst().orElseThrow();
    }

    public List<Map<String, Object>> history(UUID orgId, UUID projectId) {
        return historyRows(orgId, projectId, null);
    }

    private List<Map<String, Object>> historyRows(UUID orgId, UUID projectId, UUID alertId) {
        return db.query("SELECT a.id, a.status, a.triggered_at, a.acknowledged_at, r.id AS rule_id, r.name AS rule_name, "
                + "d.status AS delivery_status, d.attempts, d.error_code FROM alert_history a "
                + "JOIN alert_rules r ON r.id = a.rule_id LEFT JOIN notification_deliveries d ON d.alert_id = a.id "
                + "WHERE r.organization_id = ? AND r.project_id = ? AND (?::uuid IS NULL OR a.id = ?::uuid) "
                + "ORDER BY a.triggered_at DESC LIMIT 100",
                (rs, n) -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("id", rs.getObject("id", UUID.class));
                    row.put("status", rs.getString("status"));
                    row.put("triggeredAt", rs.getTimestamp("triggered_at").toInstant());
                    Timestamp acknowledged = rs.getTimestamp("acknowledged_at");
                    row.put("acknowledgedAt", acknowledged == null ? null : acknowledged.toInstant());
                    row.put("ruleId", rs.getObject("rule_id", UUID.class));
                    row.put("ruleName", rs.getString("rule_name"));
                    row.put("deliveryStatus", rs.getString("delivery_status"));
                    row.put("deliveryAttempts", rs.getInt("attempts"));
                    row.put("deliveryError", rs.getString("error_code"));
                    return row;
                }, orgId, projectId, alertId, alertId);
    }

    @Transactional
    public Map<String, Object> acknowledge(UUID orgId, UUID projectId, UUID alertId, UUID actorId) {
        int updated = db.update("UPDATE alert_history a SET status = 'ACKNOWLEDGED', "
                + "acknowledged_by = COALESCE(a.acknowledged_by, ?), acknowledged_at = COALESCE(a.acknowledged_at, now()) "
                + "FROM alert_rules r WHERE a.id = ? AND a.rule_id = r.id AND r.organization_id = ? AND r.project_id = ? "
                + "AND a.status IN ('TRIGGERED', 'ACKNOWLEDGED')", actorId, alertId, orgId, projectId);
        if (updated == 0) throw new ApiException(HttpStatus.NOT_FOUND, "ALERT_NOT_FOUND", "Alert not found");
        audit(orgId, actorId, "alert.acknowledged", alertId);
        return historyRows(orgId, projectId, alertId).getFirst();
    }

    private void audit(UUID orgId, UUID actorId, String action, UUID id) {
        db.update("INSERT INTO audit_logs (id, organization_id, actor_id, action, resource_type, resource_id) "
                + "VALUES (?, ?, ?, ?, 'alert', ?)", UUID.randomUUID(), orgId, actorId, action, id);
    }

    private static Map<String, Object> rule(java.sql.ResultSet rs) throws java.sql.SQLException {
        return Map.of("id", rs.getObject("id", UUID.class), "name", rs.getString("name"),
                "type", rs.getString("type"), "threshold", rs.getInt("threshold"),
                "windowMinutes", rs.getInt("window_minutes"), "telegramChatId", rs.getString("chat_id"),
                "cooldownSeconds", rs.getInt("cooldown_seconds"), "enabled", rs.getBoolean("enabled"),
                "createdAt", rs.getTimestamp("created_at").toInstant());
    }
}
