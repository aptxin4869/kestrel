package dev.kestrel.errors;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ErrorContracts {
    private ErrorContracts() {}

    public record Batch(List<Incoming> events) {}
    public record Incoming(UUID id, Instant timestamp, String environment, String service,
            ExceptionData exception, String traceId, String userId, String release, JsonNode attributes) {}
    public record ExceptionData(String type, String message, List<Frame> frames) {}
    public record Frame(String file, String function, Integer line, Integer column, Boolean inApp) {}
    public record Stored(UUID id, UUID organizationId, UUID projectId, String environment, String service,
            Instant timestamp, String exceptionType, String message, List<Frame> frames,
            String traceId, String userId, String release, JsonNode attributes, String fingerprint) {}
    public record QueuedBatch(List<Stored> events) {}
}
