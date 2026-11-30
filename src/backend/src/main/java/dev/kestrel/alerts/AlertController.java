package dev.kestrel.alerts;

import dev.kestrel.identity.ApiEnvelope;
import dev.kestrel.identity.ApiException;
import dev.kestrel.identity.IdentityService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/alerts")
@ConditionalOnProperty(name = "kestrel.role", havingValue = "query", matchIfMissing = true)
public class AlertController {
    private final IdentityService identity;
    private final AlertService alerts;

    public AlertController(IdentityService identity, AlertService alerts) {
        this.identity = identity;
        this.alerts = alerts;
    }

    @GetMapping("/rules")
    public ApiEnvelope<List<Map<String, Object>>> rules(@AuthenticationPrincipal Jwt jwt,
            @RequestParam UUID projectId, HttpServletRequest request) {
        UUID orgId = identity.projectOrganization(projectId);
        identity.requireMembership(orgId, userId(jwt), false);
        return ApiEnvelope.of(alerts.rules(orgId, projectId), request);
    }

    @PostMapping("/rules")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiEnvelope<Map<String, Object>> create(@AuthenticationPrincipal Jwt jwt, @RequestParam UUID projectId,
            @RequestBody RuleInput input, HttpServletRequest request) {
        UUID orgId = identity.projectOrganization(projectId);
        identity.requireMembership(orgId, userId(jwt), true);
        validate(input);
        return ApiEnvelope.of(alerts.create(orgId, projectId, userId(jwt), input), request);
    }

    @PatchMapping("/rules/{id}")
    public ApiEnvelope<Map<String, Object>> update(@AuthenticationPrincipal Jwt jwt, @RequestParam UUID projectId,
            @PathVariable UUID id, @RequestBody RuleInput input, HttpServletRequest request) {
        UUID orgId = identity.projectOrganization(projectId);
        identity.requireMembership(orgId, userId(jwt), true);
        validate(input);
        return ApiEnvelope.of(alerts.update(orgId, projectId, id, userId(jwt), input), request);
    }

    @GetMapping("/history")
    public ApiEnvelope<List<Map<String, Object>>> history(@AuthenticationPrincipal Jwt jwt,
            @RequestParam UUID projectId, HttpServletRequest request) {
        UUID orgId = identity.projectOrganization(projectId);
        identity.requireMembership(orgId, userId(jwt), false);
        return ApiEnvelope.of(alerts.history(orgId, projectId), request);
    }

    @PostMapping("/history/{id}/acknowledge")
    public ApiEnvelope<Map<String, Object>> acknowledge(@AuthenticationPrincipal Jwt jwt,
            @RequestParam UUID projectId, @PathVariable UUID id, HttpServletRequest request) {
        UUID orgId = identity.projectOrganization(projectId);
        identity.requireIssueEditor(orgId, userId(jwt));
        return ApiEnvelope.of(alerts.acknowledge(orgId, projectId, id, userId(jwt)), request);
    }

    private static UUID userId(Jwt jwt) { return UUID.fromString(jwt.getSubject()); }

    private static void validate(RuleInput input) {
        if (input == null || input.name() == null || input.name().isBlank() || input.name().length() > 160
                || input.threshold() == null || input.threshold() < 1 || input.threshold() > 100_000
                || input.windowMinutes() == null || input.windowMinutes() < 1 || input.windowMinutes() > 60
                || input.cooldownSeconds() == null || input.cooldownSeconds() < 0 || input.cooldownSeconds() > 86_400
                || input.telegramChatId() == null || !input.telegramChatId().matches("-?[0-9]{1,20}")
                || input.enabled() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ALERT_RULE", "Invalid alert rule");
        }
    }

    public record RuleInput(String name, Integer threshold, Integer windowMinutes, Integer cooldownSeconds,
            String telegramChatId, Boolean enabled) {}
}
