package dev.kestrel.logs;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class LogContracts {
    private LogContracts() {}

    public record Batch(List<Incoming> events) {}

    public record Incoming(UUID id, Instant timestamp, String environment, String service, String level,
            String message, String traceId, String spanId, String requestId, String userId,
            JsonNode attributes, JsonNode resource) {}

    public record Stored(UUID id, UUID organizationId, UUID projectId, String environment, String service,
            Instant timestamp, Instant receivedAt, String level, String message, String traceId, String spanId,
            String requestId, String userId, JsonNode attributes, JsonNode resource) {}

    public record QueuedBatch(List<Stored> events) {}
}
