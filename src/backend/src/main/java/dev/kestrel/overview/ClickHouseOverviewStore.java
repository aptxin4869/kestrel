package dev.kestrel.overview;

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
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
public class ClickHouseOverviewStore {
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final ObjectMapper mapper;
    private final String baseUrl;
    private final String authorization;

    public ClickHouseOverviewStore(ObjectMapper mapper, @Value("${kestrel.clickhouse.url}") String baseUrl,
            @Value("${kestrel.clickhouse.username}") String username,
            @Value("${kestrel.clickhouse.password}") String password) {
        this.mapper = mapper;
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.authorization = "Basic " + Base64.getEncoder().encodeToString(
                (username + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    public Metrics summarize(UUID orgId, UUID projectId, Instant from, Instant to,
            String environment, String service) {
        Map<String, String> params = parameters(orgId, projectId, from, to, environment, service);
        String filter = filter(environment, service);
        String sql = "SELECT (SELECT uniqExact(id) FROM kestrel.logs WHERE " + filter + ") AS log_events, "
                + "(SELECT uniqExact(id) FROM kestrel.error_events WHERE " + filter + ") AS error_events, "
                + "(SELECT uniqExactIf(user_id, user_id != '') FROM kestrel.error_events WHERE " + filter
                + ") AS affected_users FORMAT JSON";
        JsonNode row = query(sql, params).path("data").path(0);
        return new Metrics(row.path("log_events").asLong(), row.path("error_events").asLong(),
                row.path("affected_users").asLong());
    }

    public List<Bucket> trend(UUID orgId, UUID projectId, Instant from, Instant to,
            String environment, String service) {
        Map<String, String> params = parameters(orgId, projectId, from, to, environment, service);
        String filter = filter(environment, service);
        String interval = Duration.between(from, to).compareTo(Duration.ofHours(2)) <= 0
                ? "1 MINUTE" : Duration.between(from, to).compareTo(Duration.ofDays(2)) <= 0 ? "1 HOUR" : "1 DAY";
        String sql = "SELECT toString(bucket) AS bucket, sum(logs) AS logs, sum(errors) AS errors FROM ("
                + "SELECT toStartOfInterval(observed_at, INTERVAL " + interval + ") AS bucket, "
                + "uniqExact(id) AS logs, toUInt64(0) AS errors FROM kestrel.logs WHERE " + filter + " GROUP BY bucket "
                + "UNION ALL SELECT toStartOfInterval(observed_at, INTERVAL " + interval + ") AS bucket, "
                + "toUInt64(0) AS logs, uniqExact(id) AS errors FROM kestrel.error_events WHERE " + filter
                + " GROUP BY bucket) GROUP BY bucket ORDER BY bucket FORMAT JSON";
        List<Bucket> result = new ArrayList<>();
        for (JsonNode row : query(sql, params).path("data")) {
            result.add(new Bucket(row.path("bucket").asText().replace(' ', 'T') + "Z",
                    row.path("logs").asLong(), row.path("errors").asLong()));
        }
        return result;
    }

    private static String filter(String environment, String service) {
        String where = "organization_id = {org:UUID} AND project_id = {project:UUID} "
                + "AND observed_at >= parseDateTime64BestEffort({from:String}) "
                + "AND observed_at < parseDateTime64BestEffort({to:String})";
        if (environment != null) where += " AND environment = {environment:String}";
        if (service != null) where += " AND service = {service:String}";
        return where;
    }

    private static Map<String, String> parameters(UUID orgId, UUID projectId, Instant from, Instant to,
            String environment, String service) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("param_org", orgId.toString());
        params.put("param_project", projectId.toString());
        params.put("param_from", from.toString());
        params.put("param_to", to.toString());
        if (environment != null) params.put("param_environment", environment);
        if (service != null) params.put("param_service", service);
        return params;
    }

    private JsonNode query(String sql, Map<String, String> params) {
        StringBuilder url = new StringBuilder(baseUrl).append("/?readonly=1&max_execution_time=8");
        params.forEach((key, value) -> url.append('&').append(URLEncoder.encode(key, StandardCharsets.UTF_8))
                .append('=').append(URLEncoder.encode(value, StandardCharsets.UTF_8)));
        HttpRequest request = HttpRequest.newBuilder(URI.create(url.toString())).timeout(Duration.ofSeconds(10))
                .header("Authorization", authorization).header("Content-Type", "text/plain; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(sql, StandardCharsets.UTF_8)).build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300)
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "OVERVIEW_UNAVAILABLE", "Overview query unavailable");
            return mapper.readTree(response.body());
        } catch (IOException exception) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "OVERVIEW_UNAVAILABLE", "Overview query unavailable");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "OVERVIEW_UNAVAILABLE", "Overview query unavailable");
        }
    }

    public record Metrics(long logEvents, long errorEvents, long affectedUsers) {}
    public record Bucket(String timestamp, long logs, long errors) {}
}
