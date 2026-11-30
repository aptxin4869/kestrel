package dev.kestrel.identity;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@ConditionalOnProperty(name = "kestrel.role", havingValue = "query", matchIfMissing = true)
public class ManagementController {
    private final IdentityService identity;

    public ManagementController(IdentityService identity) {
        this.identity = identity;
    }

    @GetMapping("/organizations")
    public ApiEnvelope<List<Map<String, Object>>> organizations(@AuthenticationPrincipal Jwt jwt, HttpServletRequest request) {
        return ApiEnvelope.of(identity.organizations(userId(jwt)), request);
    }

    @GetMapping("/organizations/{organizationId}/projects")
    public ApiEnvelope<List<Map<String, Object>>> projects(@PathVariable UUID organizationId,
            @AuthenticationPrincipal Jwt jwt, HttpServletRequest request) {
        return ApiEnvelope.of(identity.projects(organizationId, userId(jwt)), request);
    }

    @PostMapping("/organizations/{organizationId}/projects")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiEnvelope<Map<String, Object>> createProject(@PathVariable UUID organizationId,
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ProjectRequest body, HttpServletRequest request) {
        return ApiEnvelope.of(identity.createProject(organizationId, userId(jwt), body.slug(), body.name()), request);
    }

    @GetMapping("/projects/{projectId}/keys")
    public ApiEnvelope<List<Map<String, Object>>> keys(@PathVariable UUID projectId,
            @AuthenticationPrincipal Jwt jwt, HttpServletRequest request) {
        return ApiEnvelope.of(identity.keys(projectId, userId(jwt)), request);
    }

    @PostMapping("/projects/{projectId}/keys")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiEnvelope<Map<String, Object>> createKey(@PathVariable UUID projectId,
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody KeyRequest body, HttpServletRequest request) {
        return ApiEnvelope.of(identity.createKey(projectId, userId(jwt), body.name()), request);
    }

    @PostMapping("/projects/{projectId}/keys/{keyId}/rotate")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiEnvelope<Map<String, Object>> rotateKey(@PathVariable UUID projectId, @PathVariable UUID keyId,
            @AuthenticationPrincipal Jwt jwt, HttpServletRequest request) {
        return ApiEnvelope.of(identity.rotateKey(projectId, keyId, userId(jwt)), request);
    }

    private static UUID userId(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }

    public record ProjectRequest(@NotBlank @Pattern(regexp = "[a-z0-9]+(?:-[a-z0-9]+)*") @Size(max = 80) String slug,
            @NotBlank @Size(max = 160) String name) {}
    public record KeyRequest(@NotBlank @Size(max = 120) String name) {}
}
