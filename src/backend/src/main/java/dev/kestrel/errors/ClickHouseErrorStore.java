package dev.kestrel.errors;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.kestrel.identity.ApiException;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
public class ClickHouseErrorStore {
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final ObjectMapper mapper;
    private final URI url;
    private final String authorization;

    public ClickHouseErrorStore(ObjectMapper mapper, @Value("${kestrel.clickhouse.url}") String baseUrl,
            @Value("${kestrel.clickhouse.username}") String username,
            @Value("${kestrel.clickhouse.password}") String password) {
        this.mapper = mapper;
        this.url = URI.create(baseUrl.replaceAll("/+$", "") + "/?date_time_input_format=best_effort&max_execution_time=8");
        this.authorization = "Basic " + Base64.getEncoder().encodeToString(
                (username + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    public void insert(ErrorContracts.Stored event, UUID issueId) {
        try {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", event.id());
            row.put("organization_id", event.organizationId());
            row.put("project_id", event.projectId());
            row.put("issue_id", issueId);
            row.put("environment", event.environment());
            row.put("service", event.service());
            row.put("observed_at", event.timestamp().toString());
            row.put("exception_type", event.exceptionType());
            row.put("message", event.message());
            row.put("stacktrace_json", mapper.writeValueAsString(event.frames()));
            row.put("trace_id", event.traceId());
            row.put("user_id", event.userId());
            row.put("release", event.release());
            row.put("attributes_json", mapper.writeValueAsString(event.attributes()));
            send("INSERT INTO kestrel.error_events FORMAT JSONEachRow\n" + mapper.writeValueAsString(row));
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to serialize error event", exception);
        }
    }

    private void send(String body) {
        HttpRequest request = HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(10))
                .header("Authorization", authorization).header("Content-Type", "text/plain; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300)
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "CLICKHOUSE_UNAVAILABLE", "Telemetry storage unavailable");
        } catch (IOException exception) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "CLICKHOUSE_UNAVAILABLE", "Telemetry storage unavailable");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "CLICKHOUSE_UNAVAILABLE", "Telemetry storage unavailable");
        }
    }
}
