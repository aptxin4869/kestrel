package dev.kestrel.alerts;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "kestrel.role", havingValue = "worker")
public class AlertWorker {
    private static final Logger LOG = LoggerFactory.getLogger(AlertWorker.class);
    private final JdbcTemplate db;
    private final AlertEvaluator evaluator;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final String telegramBase;
    private final String telegramToken;

    public AlertWorker(JdbcTemplate db, AlertEvaluator evaluator, ObjectMapper mapper,
            @Value("${kestrel.telegram.base-url:https://api.telegram.org}") String telegramBase,
            @Value("${kestrel.telegram.bot-token:}") String telegramToken) {
        this.db = db;
        this.evaluator = evaluator;
        this.mapper = mapper;
        this.telegramBase = telegramBase.replaceAll("/+$", "");
        this.telegramToken = telegramToken;
    }

    @Scheduled(fixedDelay = 30_000)
    public void evaluate() {
        for (UUID ruleId : evaluator.enabledRuleIds()) {
            try { evaluator.evaluate(ruleId); }
            catch (RuntimeException exception) { LOG.error("Alert rule {} evaluation failed", ruleId, exception); }
        }
    }

    @Scheduled(fixedDelay = 5_000)
    public void deliver() {
        List<Delivery> deliveries = db.query("SELECT d.id, d.attempts, r.name, r.condition_json->>'telegramChatId' AS chat_id "
                + "FROM notification_deliveries d JOIN alert_history a ON a.id = d.alert_id "
                + "JOIN alert_rules r ON r.id = a.rule_id WHERE d.status = 'PENDING' AND d.channel = 'TELEGRAM' "
                + "AND (d.last_attempt_at IS NULL OR d.last_attempt_at < now() - INTERVAL '10 seconds') "
                + "ORDER BY a.triggered_at LIMIT 20", (rs, n) -> new Delivery(rs.getObject("id", UUID.class),
                rs.getInt("attempts"), rs.getString("name"), rs.getString("chat_id")));
        for (Delivery delivery : deliveries) {
            String error = send(delivery);
            int attempts = delivery.attempts() + 1;
            String status = error == null ? "SENT" : attempts >= 3 || "TELEGRAM_NOT_CONFIGURED".equals(error)
                    ? "FAILED" : "PENDING";
            db.update("UPDATE notification_deliveries SET status = ?, attempts = ?, last_attempt_at = now(), error_code = ? "
                    + "WHERE id = ? AND status = 'PENDING'", status, attempts, error, delivery.id());
        }
    }

    private String send(Delivery delivery) {
        if (telegramToken.isBlank()) return "TELEGRAM_NOT_CONFIGURED";
        try {
            String body = mapper.writeValueAsString(Map.of("chat_id", delivery.chatId(),
                    "text", "KESTREL alert: " + delivery.ruleName() + " exceeded its error threshold."));
            HttpRequest request = HttpRequest.newBuilder(URI.create(telegramBase + "/bot" + telegramToken + "/sendMessage"))
                    .timeout(Duration.ofSeconds(8)).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            return response.statusCode() == 200 && mapper.readTree(response.body()).path("ok").asBoolean()
                    ? null : "TELEGRAM_REJECTED";
        } catch (IOException exception) {
            return "TELEGRAM_UNAVAILABLE";
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return "TELEGRAM_UNAVAILABLE";
        } catch (IllegalArgumentException exception) {
            return "TELEGRAM_CONFIG_INVALID";
        }
    }

    private record Delivery(UUID id, int attempts, String ruleName, String chatId) {}
}
