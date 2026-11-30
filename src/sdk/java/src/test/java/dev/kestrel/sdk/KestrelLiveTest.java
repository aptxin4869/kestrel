package dev.kestrel.sdk;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

class KestrelLiveTest {
    @Test
    @EnabledIfEnvironmentVariable(named = "KESTREL_API_KEY", matches = "kst_.*")
    void sendsScrubbedLogAndReadsItBack() throws Exception {
        String ingest = System.getenv("KESTREL_INGEST_URL");
        String query = System.getenv("KESTREL_QUERY_URL");
        String key = System.getenv("KESTREL_API_KEY");
        String projectId = System.getenv("KESTREL_PROJECT_ID");
        String token = System.getenv("KESTREL_ACCESS_TOKEN");
        assertNotNull(ingest);
        assertNotNull(query);
        assertNotNull(projectId);
        assertNotNull(token);
        java.util.UUID id;
        try (var client = new KestrelClient(URI.create(ingest), key, "java-sdk-test", "production",
                new KestrelClient.Options(10, 100, 1, Duration.ZERO))) {
            id = client.log(KestrelClient.Level.ERROR, "password=private-test", Map.of(
                    "token", "private-test", "http_status", 504));
            assertNotNull(id);
            assertTrue(client.flush());
        }
        HttpClient http = HttpClient.newHttpClient();
        ObjectMapper mapper = new ObjectMapper();
        URI list = URI.create(query + "/api/v1/logs?projectId=" + URLEncoder.encode(projectId, StandardCharsets.UTF_8));
        boolean found = false;
        for (int attempt = 0; attempt < 60; attempt++) {
            HttpRequest request = HttpRequest.newBuilder(list).timeout(Duration.ofSeconds(5))
                    .header("Authorization", "Bearer " + token).GET().build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            assertTrue(response.statusCode() == 200, "log query failed with HTTP " + response.statusCode());
            for (var event : mapper.readTree(response.body()).path("data")) {
                if (id.toString().equals(event.path("id").asText())) {
                    assertFalse(event.path("message").asText().contains("private-test"));
                    assertFalse(event.path("attributes").has("token"));
                    found = true;
                    break;
                }
            }
            if (found) break;
            Thread.sleep(2000);
        }
        assertTrue(found, "SDK log did not become queryable");
    }
}
