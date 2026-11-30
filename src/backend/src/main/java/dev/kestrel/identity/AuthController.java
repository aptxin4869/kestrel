package dev.kestrel.identity;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@ConditionalOnProperty(name = "kestrel.role", havingValue = "query", matchIfMissing = true)
public class AuthController {
    private final IdentityService identity;

    public AuthController(IdentityService identity) {
        this.identity = identity;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiEnvelope<IdentityService.Session> register(@Valid @RequestBody RegisterRequest body, HttpServletRequest request) {
        return ApiEnvelope.of(identity.register(body.email(), body.password(), body.displayName(),
                body.organizationName(), body.organizationSlug()), request);
    }

    @PostMapping("/login")
    public ApiEnvelope<IdentityService.Session> login(@Valid @RequestBody LoginRequest body, HttpServletRequest request) {
        return ApiEnvelope.of(identity.login(body.email(), body.password()), request);
    }

    @PostMapping("/refresh")
    public ApiEnvelope<IdentityService.Session> refresh(@Valid @RequestBody RefreshRequest body, HttpServletRequest request) {
        return ApiEnvelope.of(identity.refresh(body.refreshToken()), request);
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody RefreshRequest body) {
        identity.logout(UUID.fromString(jwt.getSubject()), body.refreshToken());
    }

    public record RegisterRequest(
            @NotBlank @Email @Size(max = 320) String email,
            @NotBlank @Size(min = 12, max = 128) String password,
            @NotBlank @Size(max = 160) String displayName,
            @NotBlank @Size(max = 160) String organizationName,
            @NotBlank @Pattern(regexp = "[a-z0-9]+(?:-[a-z0-9]+)*") @Size(max = 80) String organizationSlug) {}

    public record LoginRequest(@NotBlank @Email String email, @NotBlank String password) {}
    public record RefreshRequest(@NotBlank String refreshToken) {}
}
