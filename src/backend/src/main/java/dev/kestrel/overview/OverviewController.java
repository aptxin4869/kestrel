package dev.kestrel.overview;

import dev.kestrel.identity.ApiEnvelope;
import dev.kestrel.identity.ApiException;
import dev.kestrel.identity.IdentityService;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/overview")
@ConditionalOnProperty(name = "kestrel.role", havingValue = "query", matchIfMissing = true)
public class OverviewController {
    private static final Pattern FILTER = Pattern.compile("[A-Za-z0-9._-]{1,120}");
    private final IdentityService identity;
    private final OverviewService overview;

    public OverviewController(IdentityService identity, OverviewService overview) {
        this.identity = identity;
        this.overview = overview;
    }

    @GetMapping
    public ApiEnvelope<OverviewService.Overview> get(@AuthenticationPrincipal Jwt jwt, @RequestParam UUID projectId,
            @RequestParam(required = false) Instant from, @RequestParam(required = false) Instant to,
            @RequestParam(required = false) String environment, @RequestParam(required = false) String service,
            HttpServletRequest request) {
        UUID orgId = identity.projectOrganization(projectId);
        identity.requireMembership(orgId, UUID.fromString(jwt.getSubject()), false);
        Instant end = to == null ? Instant.now() : to;
        Instant start = from == null ? end.minus(Duration.ofHours(24)) : from;
        if (!start.isBefore(end) || Duration.between(start, end).compareTo(Duration.ofDays(30)) > 0
                || end.isAfter(Instant.now().plus(Duration.ofHours(24)))
                || environment != null && (environment.length() > 80 || !FILTER.matcher(environment).matches())
                || service != null && !FILTER.matcher(service).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_OVERVIEW_QUERY", "Invalid overview filters");
        }
        return ApiEnvelope.of(overview.summarize(orgId, projectId, start, end, environment, service), request);
    }
}
