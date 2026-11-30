package dev.kestrel.health;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

@Component("clickHouse")
public class ClickHouseHealthIndicator implements HealthIndicator {
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final URI uri;
    private final String authorization;

    public ClickHouseHealthIndicator(@Value("${kestrel.clickhouse.url}") String baseUrl,
            @Value("${kestrel.clickhouse.username}") String username,
            @Value("${kestrel.clickhouse.password}") String password) {
        this.uri = URI.create(baseUrl.replaceAll("/+$", "") + "/?readonly=1&max_execution_time=2");
        this.authorization = "Basic " + Base64.getEncoder().encodeToString(
                (username + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public Health health() {
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(3))
                .header("Authorization", authorization)
                .POST(HttpRequest.BodyPublishers.ofString("SELECT 1", StandardCharsets.UTF_8)).build();
        try {
            HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
            return response.statusCode() == 200 ? Health.up().build() : Health.down().build();
        } catch (IOException exception) {
            return Health.down().build();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return Health.down().build();
        }
    }
}
