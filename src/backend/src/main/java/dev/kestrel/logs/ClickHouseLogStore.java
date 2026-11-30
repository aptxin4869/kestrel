package dev.kestrel.logs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.kestrel.identity.ApiException;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
public class ClickHouseLogStore {
    private static final String COLUMNS = "id, environment, service, toString(observed_at) AS timestamp, "
            + "toString(received_at) AS received_at, level, message, trace_id, span_id, request_id, user_id, "
            + "attributes_json, resource_json";
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final ObjectMapper mapper;
    private final String baseUrl;
    private final String authHeader;

    public ClickHouseLogStore(ObjectMapper mapper, @Value("${kestrel.clickhouse.url}") String baseUrl,
            @Value("${kestrel.clickhouse.username}") String username,
            @Value("${kestrel.clickhouse.password}") String password) {
        this.mapper = mapper;
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.authHeader = "Basic " + Base64.getEncoder().encodeToString(
                (username + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    public void insert(List<LogContracts.Stored> events) {
        StringBuilder body = new StringBuilder("INSERT INTO kestrel.logs FORMAT JSONEachRow\n");
        try {
            for (LogContracts.Stored event : events) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", event.id());
                row.put("organization_id", event.organizationId());
                row.put("project_id", event.projectId());
                row.put("environment", event.environment());
                row.put("service", event.service());
                row.put("observed_at", event.timestamp().toString());
                row.put("received_at", event.receivedAt().toString());
                row.put("level", event.level());
                row.put("message", event.message());
                row.put("trace_id", event.traceId());
                row.put("span_id", event.spanId());
                row.put("request_id", event.requestId());
                row.put("user_id", event.userId());
                row.put("attributes_json", mapper.writeValueAsString(event.attributes()));
                row.put("resource_json", mapper.writeValueAsString(event.resource()));
                body.append(mapper.writeValueAsString(row)).append('\n');
            }
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to serialize validated log batch", exception);
        }
        send(body.toString(), Map.of("date_time_input_format", "best_effort"), false);
    }

    public SearchPage search(UUID organizationId, UUID projectId, Instant from, Instant to,
            String environment, String service, String level, String text, String traceId,
            String requestId, String userId, String cursor, int limit) {
        String filterHash = sha256(organizationId + "|" + projectId + "|" + from + "|" + to + "|"
                + environment + "|" + service + "|" + level + "|" + text + "|" + traceId + "|" + requestId + "|" + userId);
        Map<String, String> parameters = new LinkedHashMap<>();
        parameters.put("param_org", organizationId.toString());
        parameters.put("param_project", projectId.toString());
        parameters.put("param_from", from.toString());
        parameters.put("param_to", to.toString());
        parameters.put("param_limit", Integer.toString(limit + 1));
        StringBuilder sql = new StringBuilder("SELECT " + COLUMNS + " FROM kestrel.logs WHERE organization_id = {org:UUID} "
                + "AND project_id = {project:UUID} AND observed_at >= parseDateTime64BestEffort({from:String}) "
                + "AND observed_at <= parseDateTime64BestEffort({to:String})");
        addFilter(sql, parameters, environment, "environment", "environment = {environment:String}");
        addFilter(sql, parameters, service, "service", "service = {service:String}");
        addFilter(sql, parameters, level, "level", "level = {level:String}");
        addFilter(sql, parameters, text, "text", "positionCaseInsensitiveUTF8(message, {text:String}) > 0");
        addFilter(sql, parameters, traceId, "trace", "trace_id = {trace:String}");
        addFilter(sql, parameters, requestId, "request", "request_id = {request:String}");
        addFilter(sql, parameters, userId, "user", "user_id = {user:String}");
        if (cursor != null && !cursor.isBlank()) {
            Cursor decoded = decodeCursor(cursor);
            if (!filterHash.equals(decoded.filterHash())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CURSOR", "Cursor does not match filters");
            }
            parameters.put("param_cursor_time", decoded.timestamp());
            parameters.put("param_cursor_id", decoded.id().toString());
            sql.append(" AND (observed_at < parseDateTime64BestEffort({cursor_time:String}) OR "
                    + "(observed_at = parseDateTime64BestEffort({cursor_time:String}) AND id < {cursor_id:UUID}))");
        }
        sql.append(" ORDER BY observed_at DESC, id DESC LIMIT {limit:UInt32} FORMAT JSON");
        List<Map<String, Object>> rows = query(sql.toString(), parameters);
        boolean more = rows.size() > limit;
        if (more) rows = new ArrayList<>(rows.subList(0, limit));
        String nextCursor = null;
        if (more && !rows.isEmpty()) {
            Map<String, Object> last = rows.getLast();
            nextCursor = encodeCursor(new Cursor((String) last.get("rawTimestamp"), UUID.fromString((String) last.get("id")), filterHash));
        }
        rows.forEach(row -> row.remove("rawTimestamp"));
        return new SearchPage(rows, nextCursor);
    }

    public Optional<Map<String, Object>> detail(UUID organizationId, UUID projectId, UUID id) {
        Map<String, String> parameters = Map.of("param_org", organizationId.toString(), "param_project", projectId.toString(),
                "param_id", id.toString());
        String sql = "SELECT " + COLUMNS + " FROM kestrel.logs WHERE organization_id = {org:UUID} "
                + "AND project_id = {project:UUID} AND id = {id:UUID} ORDER BY received_at DESC LIMIT 1 FORMAT JSON";
        List<Map<String, Object>> rows = query(sql, parameters);
        if (rows.isEmpty()) return Optional.empty();
        rows.getFirst().remove("rawTimestamp");
        return Optional.of(rows.getFirst());
    }

    private List<Map<String, Object>> query(String sql, Map<String, String> parameters) {
        JsonNode root;
        try {
            root = mapper.readTree(send(sql, parameters, true));
        } catch (IOException exception) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "QUERY_UNAVAILABLE", "Log query unavailable");
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (JsonNode item : root.path("data")) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", item.path("id").asText());
            row.put("environment", item.path("environment").asText());
            row.put("service", item.path("service").asText());
            String timestamp = item.path("timestamp").asText();
            row.put("rawTimestamp", timestamp);
            row.put("timestamp", timestamp.replace(' ', 'T') + "Z");
            row.put("receivedAt", item.path("received_at").asText().replace(' ', 'T') + "Z");
            row.put("level", item.path("level").asText());
            row.put("message", item.path("message").asText());
            row.put("traceId", item.path("trace_id").asText());
            row.put("spanId", item.path("span_id").asText());
            row.put("requestId", item.path("request_id").asText());
            row.put("userId", item.path("user_id").asText());
            try {
                row.put("attributes", mapper.readTree(item.path("attributes_json").asText("{}")));
                row.put("resource", mapper.readTree(item.path("resource_json").asText("{}")));
            } catch (IOException exception) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "QUERY_UNAVAILABLE", "Log data unavailable");
            }
            rows.add(row);
        }
        return rows;
    }

    private String send(String sql, Map<String, String> parameters, boolean readOnly) {
        StringBuilder url = new StringBuilder(baseUrl).append("/?max_execution_time=8");
        if (readOnly) url.append("&readonly=1");
        parameters.forEach((key, value) -> url.append('&').append(encode(key)).append('=').append(encode(value)));
        HttpRequest request = HttpRequest.newBuilder(URI.create(url.toString()))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", authHeader)
                .header("Content-Type", "text/plain; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(sql, StandardCharsets.UTF_8))
                .build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "CLICKHOUSE_UNAVAILABLE", "Telemetry storage unavailable");
            }
            return response.body();
        } catch (IOException exception) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "CLICKHOUSE_UNAVAILABLE", "Telemetry storage unavailable");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "CLICKHOUSE_UNAVAILABLE", "Telemetry storage unavailable");
        }
    }

    private static void addFilter(StringBuilder sql, Map<String, String> params, String value, String name, String condition) {
        if (value != null && !value.isBlank()) {
            params.put("param_" + name, value);
            sql.append(" AND ").append(condition);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private String encodeCursor(Cursor cursor) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mapper.writeValueAsBytes(cursor));
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private Cursor decodeCursor(String raw) {
        try {
            if (raw.length() > 1024) throw new IllegalArgumentException();
            Cursor decoded = mapper.readValue(Base64.getUrlDecoder().decode(raw), Cursor.class);
            if (decoded.timestamp() == null || decoded.id() == null || decoded.filterHash() == null) {
                throw new IllegalArgumentException();
            }
            Instant.parse(decoded.timestamp().replace(' ', 'T') + "Z");
            return decoded;
        } catch (IOException | IllegalArgumentException | java.time.DateTimeException exception) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CURSOR", "Invalid log cursor");
        }
    }

    private static String sha256(String raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    public record SearchPage(List<Map<String, Object>> data, String nextCursor) {}
    private record Cursor(String timestamp, UUID id, String filterHash) {}
}
