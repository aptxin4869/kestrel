package dev.kestrel.errors;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.kestrel.identity.ApiEnvelope;
import dev.kestrel.identity.ApiException;
import dev.kestrel.identity.ProjectKeyAuthenticator;
import dev.kestrel.logs.LogSanitizer;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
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
public class ErrorIngestController {
    public static final String STREAM = "kestrel:errors:v1";
    private static final int MAX_BODY = 1_048_576;
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9._-]{1,120}");
    private final ObjectMapper mapper;
    private final ProjectKeyAuthenticator keys;
    private final JdbcTemplate db;
    private final StringRedisTemplate redis;
    private final LogSanitizer sanitizer;

    public ErrorIngestController(ObjectMapper mapper, ProjectKeyAuthenticator keys, JdbcTemplate db,
            StringRedisTemplate redis, LogSanitizer sanitizer) {
        this.mapper = mapper.copy().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true);
        this.keys = keys;
        this.db = db;
        this.redis = redis;
        this.sanitizer = sanitizer;
    }

    @PostMapping("/events")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiEnvelope<Map<String, Integer>> ingest(HttpServletRequest request) throws IOException {
        var scope = keys.authenticateEvents(request.getHeader("Authorization"));
        if (request.getContentType() == null || !request.getContentType().toLowerCase(Locale.ROOT).startsWith("application/json"))
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE", "Send application/json");
        if (request.getHeader("Content-Encoding") != null)
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_ENCODING", "Send uncompressed JSON");
        byte[] body = request.getInputStream().readNBytes(MAX_BODY + 1);
        if (body.length > MAX_BODY)
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE", "Error batch exceeds 1 MiB");
        ErrorContracts.Batch batch;
        try {
            batch = mapper.readValue(body, ErrorContracts.Batch.class);
        } catch (JsonProcessingException exception) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ERROR_BATCH", "Invalid error batch JSON");
        }
        if (batch.events() == null || batch.events().isEmpty() || batch.events().size() > 100)
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ERROR_BATCH", "Batch must contain 1 to 100 events");
        List<String> allowed = db.queryForList("SELECT name FROM environments WHERE project_id = ?", String.class, scope.projectId());
        List<ErrorContracts.Stored> stored = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        Instant now = Instant.now();
        for (ErrorContracts.Incoming event : batch.events()) {
            validate(event, allowed, seen, now);
            if (mapper.writeValueAsBytes(event).length > 65_536)
                throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "EVENT_TOO_LARGE", "Error event exceeds 64 KiB");
            String message = sanitizer.message(event.exception().message());
            String type = sanitizer.message(event.exception().type());
            List<ErrorContracts.Frame> frames = event.exception().frames().stream()
                    .map(frame -> new ErrorContracts.Frame(sanitizer.message(frame.file()),
                            sanitizer.message(frame.function()), frame.line(), frame.column(), frame.inApp())).toList();
            stored.add(new ErrorContracts.Stored(event.id(), scope.organizationId(), scope.projectId(), event.environment(),
                    event.service(), event.timestamp(), type, message, frames,
                    event.traceId() == null ? "" : event.traceId(), event.userId() == null ? "" : sanitizer.message(event.userId()),
                    event.release() == null ? "" : sanitizer.message(event.release()), sanitizer.structured(event.attributes()),
                    ErrorFingerprint.of(scope.projectId(), type, message, frames)));
        }
        String rateKey = "kestrel:rate:errors:" + scope.projectId() + ":" + now.getEpochSecond() / 60;
        try {
            Long count = redis.opsForValue().increment(rateKey, stored.size());
            if (count != null && count == stored.size()) redis.expire(rateKey, java.time.Duration.ofMinutes(2));
            if (count != null && count > 10_000)
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Project error rate limit exceeded");
            Long queueSize = redis.opsForStream().size(STREAM);
            if (queueSize != null && queueSize > 10_000)
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "INGEST_BACKPRESSURE", "Error queue is full");
            redis.opsForStream().add(STREAM, Map.of("payload", mapper.writeValueAsString(new ErrorContracts.QueuedBatch(stored))));
        } catch (org.springframework.dao.DataAccessException exception) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "INGEST_UNAVAILABLE", "Error queue unavailable");
        }
        return ApiEnvelope.of(Map.of("accepted", stored.size(), "rejected", 0), request);
    }

    private static void validate(ErrorContracts.Incoming event, List<String> allowed, Set<UUID> seen, Instant now) {
        if (event == null || event.id() == null || !seen.add(event.id()) || event.timestamp() == null
                || event.timestamp().isBefore(now.minus(30, ChronoUnit.DAYS)) || event.timestamp().isAfter(now.plus(24, ChronoUnit.HOURS))
                || event.environment() == null || !allowed.contains(event.environment()) || event.service() == null
                || !NAME.matcher(event.service()).matches() || event.exception() == null
                || event.exception().type() == null || event.exception().type().isBlank() || event.exception().type().length() > 512
                || event.exception().message() == null || event.exception().message().isBlank()
                || event.exception().message().length() > 16_384 || event.exception().frames() == null
                || event.exception().frames().size() > 100 || event.exception().frames().stream().anyMatch(frame -> frame == null
                    || frame.file() == null || frame.file().length() > 1024 || frame.function() == null
                    || frame.function().length() > 512 || frame.line() != null && frame.line() < 0
                    || frame.column() != null && frame.column() < 0)
                || event.traceId() != null && !event.traceId().matches("[0-9a-fA-F]{32}")
                || event.userId() != null && event.userId().length() > 256
                || event.release() != null && event.release().length() > 120)
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ERROR_EVENT", "Invalid error event");
    }
}
