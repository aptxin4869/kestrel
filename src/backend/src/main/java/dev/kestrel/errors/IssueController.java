package dev.kestrel.errors;

import dev.kestrel.identity.ApiEnvelope;
import dev.kestrel.identity.ApiException;
import dev.kestrel.identity.IdentityService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/issues")
@ConditionalOnProperty(name = "kestrel.role", havingValue = "query", matchIfMissing = true)
public class IssueController {
    private static final Set<String> STATUSES = Set.of("NEW", "ONGOING", "RESOLVED", "IGNORED");
    private static final Set<String> SEVERITIES = Set.of("CRITICAL", "HIGH", "MEDIUM", "LOW");
    private final IdentityService identity;
    private final ErrorIssueService issues;

    public IssueController(IdentityService identity, ErrorIssueService issues) {
        this.identity = identity;
        this.issues = issues;
    }

    @GetMapping
    public Page list(@AuthenticationPrincipal Jwt jwt, @RequestParam UUID projectId,
            @RequestParam(required = false) String status, @RequestParam(defaultValue = "50") int limit,
            HttpServletRequest request) {
        UUID orgId = identity.projectOrganization(projectId);
        identity.requireMembership(orgId, UUID.fromString(jwt.getSubject()), false);
        if (status != null && !STATUSES.contains(status) || limit < 1 || limit > 200)
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ISSUE_QUERY", "Invalid issue filters");
        return new Page(issues.list(orgId, projectId, status, limit), new CursorPage(null),
                (String) request.getAttribute("requestId"));
    }

    @GetMapping("/{id}")
    public ApiEnvelope<Map<String, Object>> detail(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @RequestParam UUID projectId, HttpServletRequest request) {
        UUID orgId = identity.projectOrganization(projectId);
        identity.requireMembership(orgId, UUID.fromString(jwt.getSubject()), false);
        return ApiEnvelope.of(issues.detail(orgId, projectId, id), request);
    }

    @PatchMapping("/{id}")
    public ApiEnvelope<Map<String, Object>> status(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @RequestParam UUID projectId, @RequestBody StatusChange change, HttpServletRequest request) {
        UUID orgId = identity.projectOrganization(projectId);
        UUID userId = UUID.fromString(jwt.getSubject());
        identity.requireIssueEditor(orgId, userId);
        if (change == null || !STATUSES.contains(change.status()))
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ISSUE_STATUS", "Invalid issue status");
        return ApiEnvelope.of(issues.status(orgId, projectId, id, change.status(), userId), request);
    }

    @GetMapping("/assignees")
    public ApiEnvelope<List<Map<String, Object>>> assignees(@AuthenticationPrincipal Jwt jwt,
            @RequestParam UUID projectId, HttpServletRequest request) {
        UUID orgId = identity.projectOrganization(projectId);
        identity.requireMembership(orgId, UUID.fromString(jwt.getSubject()), false);
        return ApiEnvelope.of(issues.assignees(orgId), request);
    }

    @PatchMapping("/{id}/severity")
    public ApiEnvelope<Map<String, Object>> severity(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @RequestParam UUID projectId, @RequestBody SeverityChange change, HttpServletRequest request) {
        UUID orgId = identity.projectOrganization(projectId);
        UUID actorId = UUID.fromString(jwt.getSubject());
        identity.requireIssueEditor(orgId, actorId);
        if (change == null || !SEVERITIES.contains(change.severity()))
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ISSUE_SEVERITY", "Invalid issue severity");
        return ApiEnvelope.of(issues.severity(orgId, projectId, id, change.severity(), actorId), request);
    }

    @PutMapping("/{id}/assignment")
    public ApiEnvelope<Map<String, Object>> assign(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @RequestParam UUID projectId, @RequestBody AssignmentChange change, HttpServletRequest request) {
        UUID orgId = identity.projectOrganization(projectId);
        UUID actorId = UUID.fromString(jwt.getSubject());
        identity.requireIssueEditor(orgId, actorId);
        if (change == null || change.userId() == null)
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ASSIGNEE", "Assignee is required");
        return ApiEnvelope.of(issues.assign(orgId, projectId, id, change.userId(), actorId), request);
    }

    @DeleteMapping("/{id}/assignment")
    public ApiEnvelope<Map<String, Object>> unassign(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @RequestParam UUID projectId, HttpServletRequest request) {
        UUID orgId = identity.projectOrganization(projectId);
        UUID actorId = UUID.fromString(jwt.getSubject());
        identity.requireIssueEditor(orgId, actorId);
        return ApiEnvelope.of(issues.assign(orgId, projectId, id, null, actorId), request);
    }

    @PostMapping("/{id}/comments")
    @org.springframework.web.bind.annotation.ResponseStatus(HttpStatus.CREATED)
    public ApiEnvelope<Map<String, Object>> comment(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @RequestParam UUID projectId, @RequestBody CommentInput input, HttpServletRequest request) {
        UUID orgId = identity.projectOrganization(projectId);
        UUID actorId = UUID.fromString(jwt.getSubject());
        identity.requireIssueEditor(orgId, actorId);
        if (input == null || input.body() == null || input.body().isBlank() || input.body().length() > 10_000)
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_COMMENT", "Comment must contain 1 to 10000 characters");
        return ApiEnvelope.of(issues.comment(orgId, projectId, id, actorId, input.body().trim()), request);
    }

    public record StatusChange(String status) {}
    public record SeverityChange(String severity) {}
    public record AssignmentChange(UUID userId) {}
    public record CommentInput(String body) {}
    public record Page(List<Map<String, Object>> data, CursorPage page, String requestId) {}
    public record CursorPage(String nextCursor) {}
}
