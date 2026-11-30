package dev.kestrel.alerts;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AlertEvaluator {
    private final JdbcTemplate db;

    public AlertEvaluator(JdbcTemplate db) { this.db = db; }

    public List<UUID> enabledRuleIds() {
        return db.query("SELECT id FROM alert_rules WHERE enabled = true AND condition_json->>'type' = 'ERROR_COUNT'",
                (rs, n) -> rs.getObject(1, UUID.class));
    }

    @Transactional
    public void evaluate(UUID ruleId) {
        List<Rule> rules = db.query("SELECT organization_id, project_id, (condition_json->>'threshold')::integer AS threshold, "
                + "(condition_json->>'windowMinutes')::integer AS window_minutes, cooldown_seconds "
                + "FROM alert_rules WHERE id = ? AND enabled = true AND condition_json->>'type' = 'ERROR_COUNT' FOR UPDATE",
                (rs, n) -> new Rule(rs.getObject("organization_id", UUID.class),
                        rs.getObject("project_id", UUID.class), rs.getInt("threshold"),
                        rs.getInt("window_minutes"), rs.getInt("cooldown_seconds")), ruleId);
        if (rules.isEmpty()) return;
        Rule rule = rules.getFirst();
        Instant now = Instant.now();
        Long count = db.queryForObject("SELECT count(*) FROM processed_error_events "
                + "WHERE organization_id = ? AND project_id = ? AND processed_at >= ?", Long.class,
                rule.organizationId(), rule.projectId(), Timestamp.from(now.minusSeconds(rule.windowMinutes() * 60L)));
        if (count == null || count < rule.threshold()) return;
        List<Instant> previous = db.query("SELECT triggered_at FROM alert_history WHERE rule_id = ? "
                + "ORDER BY triggered_at DESC LIMIT 1", (rs, n) -> rs.getTimestamp(1).toInstant(), ruleId);
        if (!previous.isEmpty() && previous.getFirst().isAfter(now.minusSeconds(rule.cooldownSeconds()))) return;
        UUID alertId = UUID.randomUUID();
        db.update("INSERT INTO alert_history (id, rule_id, status, triggered_at) VALUES (?, ?, 'TRIGGERED', ?)",
                alertId, ruleId, Timestamp.from(now));
        db.update("INSERT INTO notification_deliveries (id, alert_id, channel, status) VALUES (?, ?, 'TELEGRAM', 'PENDING')",
                UUID.randomUUID(), alertId);
    }

    private record Rule(UUID organizationId, UUID projectId, int threshold, int windowMinutes, int cooldownSeconds) {}
}
