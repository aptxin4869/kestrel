package dev.kestrel.sdk;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

public final class KestrelClient implements AutoCloseable {
    public enum Level { TRACE, DEBUG, INFO, WARN, ERROR, FATAL }

    public record Context(String traceId, String spanId, String requestId, String userId,
            Map<String, ?> resource) {
        public static Context empty() { return new Context(null, null, null, null, Map.of()); }
    }

    public record Options(int batchSize, int maxQueueSize, int maxRetries, Duration flushInterval) {
        public static Options defaults() { return new Options(100, 10_000, 3, Duration.ofSeconds(2)); }
    }

    interface Transport {
        Response send(URI uri, String apiKey, String body) throws IOException, InterruptedException;
    }

    record Response(int status, long retryAfterMillis) {}

    interface Sleeper { void sleep(long millis) throws InterruptedException; }

    private static final int MAX_EVENT_BYTES = 65_536;
    private static final int MAX_BATCH_BYTES = 1_048_576;
    private final ObjectMapper mapper = new ObjectMapper();
    private final ArrayDeque<Map<String, Object>> queue = new ArrayDeque<>();
    private final ReentrantLock flushLock = new ReentrantLock();
    private final AtomicBoolean flushScheduled = new AtomicBoolean();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "kestrel-java-sdk");
        thread.setDaemon(true);
        return thread;
    });
    private final URI ingestUri;
    private final String apiKey;
    private final String service;
    private final String environment;
    private final Options options;
    private final Transport transport;
    private final Sleeper sleeper;
    private boolean closed;
    private long droppedCount;

    public KestrelClient(URI endpoint, String apiKey, String service, String environment) {
        this(endpoint, apiKey, service, environment, Options.defaults());
    }

    public KestrelClient(URI endpoint, String apiKey, String service, String environment, Options options) {
        this(endpoint, apiKey, service, environment, options, new HttpTransport(), Thread::sleep);
    }

    KestrelClient(URI endpoint, String apiKey, String service, String environment,
            Options options, Transport transport, Sleeper sleeper) {
        if (endpoint == null || !("http".equals(endpoint.getScheme()) || "https".equals(endpoint.getScheme()))
                || endpoint.getHost() == null) throw new IllegalArgumentException("endpoint must be an HTTP URL");
        if (apiKey == null || !apiKey.startsWith("kst_")) throw new IllegalArgumentException("project API key is required");
        if (service == null || !service.matches("[A-Za-z0-9._-]{1,120}")) throw new IllegalArgumentException("invalid service");
        if (environment == null || environment.isBlank() || environment.length() > 80)
            throw new IllegalArgumentException("invalid environment");
        if (options == null || options.batchSize() < 1 || options.batchSize() > 500
                || options.maxQueueSize() < options.batchSize() || options.maxRetries() < 0 || options.maxRetries() > 10
                || options.flushInterval() == null || options.flushInterval().isNegative())
            throw new IllegalArgumentException("invalid SDK options");
        this.ingestUri = endpoint.resolve("/api/v1/ingest/logs");
        this.apiKey = apiKey;
        this.service = service;
        this.environment = environment;
        this.options = options;
        this.transport = transport;
        this.sleeper = sleeper;
        if (!options.flushInterval().isZero()) {
            long intervalMillis = Math.max(1, options.flushInterval().toMillis());
            scheduler.scheduleWithFixedDelay(this::flushQuietly, intervalMillis, intervalMillis, TimeUnit.MILLISECONDS);
        }
    }

    public UUID log(Level level, String message, Map<String, ?> attributes) {
        return log(level, message, attributes, Context.empty());
    }

    public UUID log(Level level, String message, Map<String, ?> attributes, Context context) {
        synchronized (queue) {
            if (closed || queue.size() >= options.maxQueueSize()) return reject();
        }
        try {
            if (level == null || message == null || message.isBlank() || message.length() > 16_384 || context == null
                    || !hexOrEmpty(context.traceId(), 32) || !hexOrEmpty(context.spanId(), 16)
                    || tooLong(context.requestId()) || tooLong(context.userId())) return reject();
            UUID id = UUID.randomUUID();
            Map<String, Object> event = new LinkedHashMap<>();
            event.put("id", id.toString());
            event.put("timestamp", Instant.now().toString());
            event.put("environment", environment);
            event.put("service", service);
            event.put("level", level.name());
            event.put("message", LogSanitizer.message(message));
            event.put("attributes", LogSanitizer.structured(attributes));
            event.put("resource", LogSanitizer.structured(context.resource()));
            if (context.traceId() != null) event.put("traceId", context.traceId());
            if (context.spanId() != null) event.put("spanId", context.spanId());
            if (context.requestId() != null) event.put("requestId", LogSanitizer.message(context.requestId()));
            if (context.userId() != null) event.put("userId", LogSanitizer.message(context.userId()));
            if (mapper.writeValueAsBytes(event).length > MAX_EVENT_BYTES) return reject();
            boolean flushNow;
            synchronized (queue) {
                if (closed || queue.size() >= options.maxQueueSize()) return reject();
                queue.addLast(event);
                flushNow = queue.size() >= options.batchSize();
            }
            if (flushNow && flushScheduled.compareAndSet(false, true)) {
                try {
                    scheduler.execute(() -> {
                        try { flushQuietly(); }
                        finally { flushScheduled.set(false); }
                    });
                } catch (RejectedExecutionException ignored) {
                    flushScheduled.set(false);
                }
            }
            return id;
        } catch (IllegalArgumentException | JsonProcessingException exception) {
            return reject();
        }
    }

    public int pendingCount() {
        synchronized (queue) { return queue.size(); }
    }

    public long droppedCount() {
        synchronized (queue) { return droppedCount; }
    }

    public boolean flush() {
        flushLock.lock();
        try {
            boolean accepted = true;
            while (true) {
                List<Map<String, Object>> batch;
                synchronized (queue) {
                    if (queue.isEmpty()) return accepted;
                    batch = new ArrayList<>(options.batchSize());
                    var iterator = queue.iterator();
                    while (iterator.hasNext() && batch.size() < options.batchSize()) batch.add(iterator.next());
                }
                String body = encode(batch);
                while (body.getBytes(StandardCharsets.UTF_8).length > MAX_BATCH_BYTES && batch.size() > 1) {
                    batch.removeLast();
                    body = encode(batch);
                }
                Outcome outcome = send(body);
                if (outcome == Outcome.RETRY) return false;
                synchronized (queue) {
                    for (int index = 0; index < batch.size(); index++) queue.removeFirst();
                    if (outcome == Outcome.REJECTED) droppedCount += batch.size();
                }
                if (outcome == Outcome.REJECTED) accepted = false;
            }
        } finally {
            flushLock.unlock();
        }
    }

    @Override
    public void close() {
        synchronized (queue) { closed = true; }
        scheduler.shutdownNow();
        flush();
    }

    private String encode(List<Map<String, Object>> events) {
        try { return mapper.writeValueAsString(Map.of("events", events)); }
        catch (JsonProcessingException exception) { throw new IllegalStateException("validated event serialization failed", exception); }
    }

    private Outcome send(String body) {
        for (int attempt = 0; attempt <= options.maxRetries(); attempt++) {
            try {
                Response response = transport.send(ingestUri, apiKey, body);
                if (response.status() == 202) return Outcome.ACCEPTED;
                if (response.status() != 429 && response.status() != 503) return Outcome.REJECTED;
                if (attempt == options.maxRetries()) return Outcome.RETRY;
                if (!pause(response.retryAfterMillis() > 0 ? Math.min(response.retryAfterMillis(), 30_000)
                        : Math.min(250L << attempt, 4_000))) return Outcome.RETRY;
            } catch (IOException exception) {
                if (attempt == options.maxRetries()) return Outcome.RETRY;
                if (!pause(Math.min(250L << attempt, 4_000))) return Outcome.RETRY;
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return Outcome.RETRY;
            }
        }
        return Outcome.RETRY;
    }

    private boolean pause(long millis) {
        try { sleeper.sleep(millis); return true; }
        catch (InterruptedException exception) { Thread.currentThread().interrupt(); return false; }
    }

    private UUID reject() {
        synchronized (queue) { droppedCount++; }
        return null;
    }

    private void flushQuietly() {
        try { flush(); }
        catch (RuntimeException ignored) { /* Keep application work independent of telemetry. */ }
    }

    private static boolean hexOrEmpty(String value, int length) {
        return value == null || value.matches("[0-9a-fA-F]{" + length + "}");
    }

    private static boolean tooLong(String value) { return value != null && value.length() > 256; }

    private enum Outcome { ACCEPTED, REJECTED, RETRY }

    private static final class HttpTransport implements Transport {
        private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

        @Override
        public Response send(URI uri, String key, String body) throws IOException, InterruptedException {
            HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Kestrel " + key)
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
            HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
            long retryAfter;
            try { retryAfter = Long.parseLong(response.headers().firstValue("Retry-After").orElse("0")) * 1000L; }
            catch (NumberFormatException exception) { retryAfter = 0; }
            return new Response(response.statusCode(), retryAfter);
        }
    }
}
