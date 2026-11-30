package dev.kestrel.logs;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.kestrel.identity.ApiEnvelope;
import dev.kestrel.identity.ApiException;
import dev.kestrel.identity.ProjectKeyAuthenticator;
import dev.kestrel.identity.ProjectKeyAuthenticator.ProjectScope;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/ingest")
@ConditionalOnProperty(name = "kestrel.role", havingValue = "ingest")
public class LogIngestController {
    public static final String STREAM = "kestrel:logs:v1";
    private static final int MAX_BODY = 1_048_576;
    private static final Pattern SERVICE = Pattern.compile("[A-Za-z0-9._-]{1,120}");
    private static final Set<String> LEVELS = Set.of("TRACE", "DEBUG", "INFO", "WARN", "ERROR", "FATAL");
    private final ObjectMapper mapper;
    private final ProjectKeyAuthenticator keys;
    private final JdbcTemplate db;
    private final StringRedisTemplate redis;
    private final LogSanitizer sanitizer;

    public LogIngestController(ObjectMapper mapper, ProjectKeyAuthenticator keys, JdbcTemplate db,
            StringRedisTemplate redis, LogSanitizer sanitizer) {
        this.mapper = mapper.copy().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true);
        this.keys = keys;
        this.db = db;
        this.redis = redis;
        this.sanitizer = sanitizer;
    }

    @PostMapping("/logs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiEnvelope<Map<String, Integer>> ingest(HttpServletRequest request) throws IOException {
        ProjectScope scope = keys.authenticateLogs(request.getHeader("Authorization"));
        if (request.getContentType() == null || !request.getContentType().toLowerCase(java.util.Locale.ROOT)
                .startsWith("application/json")) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE", "Send application/json");
        }
        if (request.getHeader("Content-Encoding") != null) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_ENCODING", "Send uncompressed JSON");
        }
        byte[] body = request.getInputStream().readNBytes(MAX_BODY + 1);
        if (body.length > MAX_BODY) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE", "Log batch exceeds 1 MiB");
        }
        LogContracts.Batch batch;
        try {
            batch = mapper.readValue(body, LogContracts.Batch.class);
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_LOG_BATCH", "Invalid log batch JSON");
        }
        if (batch.events() == null || batch.events().isEmpty() || batch.events().size() > 500) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_LOG_BATCH", "Batch must contain 1 to 500 events");
        }
        List<String> allowedEnvironments = db.queryForList("SELECT name FROM environments WHERE project_id = ?",
                String.class, scope.projectId());
        Set<UUID> seen = new HashSet<>();
        Instant receivedAt = Instant.now();
        List<LogContracts.Stored> stored = new ArrayList<>(batch.events().size());
        for (LogContracts.Incoming event : batch.events()) {
            validate(event, allowedEnvironments, seen, receivedAt);
            if (mapper.writeValueAsBytes(event).length > 65_536) {
                throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "EVENT_TOO_LARGE", "Log event exceeds 64 KiB");
            }
            stored.add(new LogContracts.Stored(event.id(), scope.organizationId(), scope.projectId(),
                    event.environment(), event.service(), event.timestamp(), receivedAt, event.level(),
                    sanitizer.message(event.message()), optional(event.traceId()), optional(event.spanId()),
                    optional(event.requestId()), optional(event.userId()), sanitizer.structured(event.attributes()),
                    sanitizer.structured(event.resource())));
        }
        String rateKey = "kestrel:rate:logs:" + scope.projectId() + ":" + receivedAt.getEpochSecond() / 60;
        try {
            Long count = redis.opsForValue().increment(rateKey, stored.size());
            if (count != null && count == stored.size()) redis.expire(rateKey, java.time.Duration.ofMinutes(2));
            if (count != null && count > 10_000) {
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Project log rate limit exceeded");
            }
            Long queueSize = redis.opsForStream().size(STREAM);
            if (queueSize != null && queueSize > 10_000) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "INGEST_BACKPRESSURE", "Log queue is full");
            }
            redis.opsForStream().add(STREAM, Map.of("payload", mapper.writeValueAsString(new LogContracts.QueuedBatch(stored))));
        } catch (org.springframework.dao.DataAccessException exception) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "INGEST_UNAVAILABLE", "Log queue unavailable");
        }
        return ApiEnvelope.of(Map.of("accepted", stored.size(), "rejected", 0), request);
    }

    private void validate(LogContracts.Incoming event, List<String> allowed, Set<UUID> seen, Instant now) {
        if (event == null || event.id() == null || !seen.add(event.id()) || event.timestamp() == null
                || event.timestamp().isBefore(now.minus(30, ChronoUnit.DAYS))
                || event.timestamp().isAfter(now.plus(24, ChronoUnit.HOURS))
                || event.environment() == null || !allowed.contains(event.environment())
                || event.service() == null || !SERVICE.matcher(event.service()).matches()
                || event.level() == null || !LEVELS.contains(event.level())
                || event.message() == null || event.message().isBlank() || event.message().length() > 16_384
                || !hexOrEmpty(event.traceId(), 32) || !hexOrEmpty(event.spanId(), 16)
                || tooLong(event.requestId()) || tooLong(event.userId())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_LOG_EVENT", "Invalid log event");
        }
    }

    private static boolean hexOrEmpty(String value, int length) {
        return value == null || value.isEmpty() || value.length() == length && value.matches("[0-9a-fA-F]+");
    }

    private static boolean tooLong(String value) {
        return value != null && value.length() > 256;
    }

    private static String optional(String value) {
        return value == null ? "" : value;
    }
}
