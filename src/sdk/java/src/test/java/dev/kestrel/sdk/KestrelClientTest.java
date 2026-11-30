package dev.kestrel.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class KestrelClientTest {
    private static final URI ENDPOINT = URI.create("http://127.0.0.1:18081");
    private static final String KEY = "kst_test-only-key";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void batchesLogsAndScrubsSecretsBeforeSending() throws Exception {
        List<String> bodies = new ArrayList<>();
        KestrelClient.Transport transport = (uri, key, body) -> {
            assertEquals("/api/v1/ingest/logs", uri.getPath());
            assertEquals(KEY, key);
            bodies.add(body);
            return new KestrelClient.Response(202, 0);
        };
        try (var client = client(transport, 5, 10, 1, ignored -> {})) {
            assertNotNull(client.log(KestrelClient.Level.ERROR, "password=private-value", Map.of(
                    "nested", Map.of("token", "private-value", "order_id", "42"))));
            assertNotNull(client.log(KestrelClient.Level.INFO, "Checkout started", Map.of()));
            assertTrue(client.flush());
            assertEquals(0, client.pendingCount());
        }
        assertEquals(1, bodies.size());
        var events = MAPPER.readTree(bodies.getFirst()).path("events");
        assertEquals(2, events.size());
        assertFalse(bodies.getFirst().contains("private-value"));
        assertEquals("password=[REDACTED]", events.get(0).path("message").asText());
        assertFalse(events.get(0).path("attributes").path("nested").has("token"));
        assertEquals("42", events.get(0).path("attributes").path("nested").path("order_id").asText());
    }

    @Test
    void retriesTransientStatusAndRetainsEventsAfterExhaustion() {
        AtomicInteger calls = new AtomicInteger();
        List<Long> waits = new ArrayList<>();
        KestrelClient.Transport transport = (uri, key, body) -> {
            int call = calls.incrementAndGet();
            return new KestrelClient.Response(call <= 2 ? 503 : 202, 0);
        };
        try (var client = client(transport, 5, 10, 1, waits::add)) {
            client.log(KestrelClient.Level.WARN, "Retry me", Map.of());
            assertFalse(client.flush());
            assertEquals(1, client.pendingCount());
            assertTrue(client.flush());
            assertEquals(0, client.pendingCount());
        }
        assertEquals(3, calls.get());
        assertEquals(List.of(250L), waits);
    }

    @Test
    void retriesTransportFailureWithTheSameEventId() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        List<String> bodies = new ArrayList<>();
        KestrelClient.Transport transport = (uri, key, body) -> {
            bodies.add(body);
            if (calls.incrementAndGet() == 1) throw new IOException("temporary network failure");
            return new KestrelClient.Response(202, 0);
        };
        try (var client = client(transport, 5, 10, 1, ignored -> {})) {
            var id = client.log(KestrelClient.Level.ERROR, "Retry safely", Map.of());
            assertTrue(client.flush());
            assertEquals(id.toString(), MAPPER.readTree(bodies.get(0)).path("events").get(0).path("id").asText());
        }
        assertEquals(2, calls.get());
        assertEquals(bodies.get(0), bodies.get(1));
    }

    @Test
    void dropsPermanentRejectionAndBoundsQueue() {
        KestrelClient.Transport rejected = (uri, key, body) -> new KestrelClient.Response(400, 0);
        try (var client = client(rejected, 5, 10, 0, ignored -> {})) {
            client.log(KestrelClient.Level.ERROR, "Bad request", Map.of());
            assertFalse(client.flush());
            assertEquals(0, client.pendingCount());
            assertEquals(1, client.droppedCount());
        }
        KestrelClient.Transport unavailable = (uri, key, body) -> new KestrelClient.Response(503, 0);
        try (var client = client(unavailable, 2, 2, 0, ignored -> {})) {
            assertNotNull(client.log(KestrelClient.Level.INFO, "First", Map.of()));
            assertNotNull(client.log(KestrelClient.Level.INFO, "Second", Map.of()));
            assertNull(client.log(KestrelClient.Level.INFO, "Third", Map.of()));
            assertEquals(2, client.pendingCount());
        }
    }

    @Test
    void rejectsInvalidCorrelationContext() {
        KestrelClient.Transport transport = (uri, key, body) -> new KestrelClient.Response(202, 0);
        try (var client = client(transport, 5, 10, 0, ignored -> {})) {
            assertNull(client.log(KestrelClient.Level.ERROR, "Bad trace", Map.of(),
                    new KestrelClient.Context("not-hex", null, null, null, Map.of())));
            assertEquals(0, client.pendingCount());
            assertEquals(1, client.droppedCount());
        }
    }

    private static KestrelClient client(KestrelClient.Transport transport, int batchSize, int maxQueue,
            int retries, KestrelClient.Sleeper sleeper) {
        return new KestrelClient(ENDPOINT, KEY, "checkout-api", "production",
                new KestrelClient.Options(batchSize, maxQueue, retries, Duration.ZERO), transport, sleeper);
    }
}
