package dev.kestrel.logs;

import dev.kestrel.identity.ApiEnvelope;
import dev.kestrel.identity.ApiException;
import dev.kestrel.identity.IdentityService;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/logs")
@ConditionalOnProperty(name = "kestrel.role", havingValue = "query", matchIfMissing = true)
public class LogQueryController {
    private final IdentityService identity;
    private final ClickHouseLogStore store;

    public LogQueryController(IdentityService identity, ClickHouseLogStore store) {
        this.identity = identity;
        this.store = store;
    }

    @GetMapping
    public LogPage list(@AuthenticationPrincipal Jwt jwt, @RequestParam UUID projectId,
            @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to,
            @RequestParam(required = false) String environment, @RequestParam(required = false) String service,
            @RequestParam(required = false) String level, @RequestParam(required = false) String text,
            @RequestParam(required = false) String traceId, @RequestParam(required = false) String requestId,
            @RequestParam(required = false) String userId, @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "50") int limit, HttpServletRequest request) {
        UUID organizationId = identity.projectOrganization(projectId);
        identity.requireMembership(organizationId, UUID.fromString(jwt.getSubject()), false);
        Instant end = to == null ? Instant.now() : to;
        Instant start = from == null ? end.minus(Duration.ofHours(1)) : from;
        if (!start.isBefore(end) || Duration.between(start, end).compareTo(Duration.ofDays(30)) > 0
                || limit < 1 || limit > 200 || tooLong(environment, 80) || tooLong(service, 120)
                || tooLong(level, 8) || tooLong(text, 200) || tooLong(traceId, 32)
                || tooLong(requestId, 256) || tooLong(userId, 256)
                || level != null && !List.of("TRACE", "DEBUG", "INFO", "WARN", "ERROR", "FATAL").contains(level)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_LOG_QUERY", "Invalid log query filters");
        }
        ClickHouseLogStore.SearchPage result = store.search(organizationId, projectId, start, end,
                environment, service, level, text, traceId, requestId, userId, cursor, limit);
        return new LogPage(result.data(), new Page(result.nextCursor()), (String) request.getAttribute("requestId"));
    }

    @GetMapping("/{id}")
    public ApiEnvelope<Map<String, Object>> detail(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @RequestParam UUID projectId, HttpServletRequest request) {
        UUID organizationId = identity.projectOrganization(projectId);
        identity.requireMembership(organizationId, UUID.fromString(jwt.getSubject()), false);
        Map<String, Object> log = store.detail(organizationId, projectId, id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "LOG_NOT_FOUND", "Log not found"));
        return ApiEnvelope.of(log, request);
    }

    private static boolean tooLong(String value, int max) {
        return value != null && value.length() > max;
    }

    public record LogPage(List<Map<String, Object>> data, Page page, String requestId) {}
    public record Page(String nextCursor) {}
}
