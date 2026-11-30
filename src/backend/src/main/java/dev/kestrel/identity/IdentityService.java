package dev.kestrel.identity;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IdentityService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcTemplate db;
    private final PasswordEncoder passwords;
    private final JwtEncoder jwtEncoder;

    public IdentityService(JdbcTemplate db, PasswordEncoder passwords, JwtEncoder jwtEncoder) {
        this.db = db;
        this.passwords = passwords;
        this.jwtEncoder = jwtEncoder;
    }

    @Transactional
    public Session register(String email, String password, String displayName, String organizationName, String organizationSlug) {
        UUID userId = UUID.randomUUID();
        UUID organizationId = UUID.randomUUID();
        db.update("INSERT INTO users (id, email, display_name, password_hash) VALUES (?, ?, ?, ?)",
                userId, email.trim().toLowerCase(), displayName.trim(), passwords.encode(password));
        db.update("INSERT INTO organizations (id, slug, name) VALUES (?, ?, ?)",
                organizationId, organizationSlug.trim().toLowerCase(), organizationName.trim());
        db.update("INSERT INTO memberships (organization_id, user_id, role) VALUES (?, ?, 'OWNER')",
                organizationId, userId);
        audit(organizationId, userId, "organization.created", "organization", organizationId);
        return newSession(userId, UUID.randomUUID(), organizationId);
    }

    @Transactional
    public Session login(String email, String password) {
        List<UserRow> users = db.query("SELECT id, password_hash FROM users WHERE lower(email) = lower(?) AND disabled_at IS NULL",
                (rs, rowNum) -> new UserRow(rs.getObject("id", UUID.class), rs.getString("password_hash")), email.trim());
        if (users.isEmpty() || !passwords.matches(password, users.getFirst().passwordHash())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid email or password");
        }
        return newSession(users.getFirst().id(), UUID.randomUUID(), null);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public Session refresh(String rawToken) {
        List<RefreshRow> rows = db.query(
                "SELECT id, user_id, family_id, expires_at, used_at, revoked_at FROM refresh_tokens WHERE token_hash = ? FOR UPDATE",
                (rs, rowNum) -> new RefreshRow(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                        rs.getObject("family_id", UUID.class), rs.getTimestamp("expires_at").toInstant(),
                        rs.getTimestamp("used_at") == null ? null : rs.getTimestamp("used_at").toInstant(),
                        rs.getTimestamp("revoked_at") == null ? null : rs.getTimestamp("revoked_at").toInstant()),
                sha256(rawToken));
        if (rows.isEmpty()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "Invalid refresh token");
        }
        RefreshRow token = rows.getFirst();
        if (token.usedAt() != null) {
            revokeFamily(token.familyId());
            throw new ApiException(HttpStatus.UNAUTHORIZED, "REFRESH_REUSE", "Refresh token was already used");
        }
        if (token.revokedAt() != null || !token.expiresAt().isAfter(Instant.now())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "Invalid refresh token");
        }
        db.update("UPDATE refresh_tokens SET used_at = now() WHERE id = ?", token.id());
        return newSession(token.userId(), token.familyId(), null);
    }

    @Transactional
    public void logout(UUID userId, String rawToken) {
        db.query("SELECT family_id FROM refresh_tokens WHERE token_hash = ? AND user_id = ? FOR UPDATE",
                (rs, rowNum) -> rs.getObject("family_id", UUID.class), sha256(rawToken), userId)
                .forEach(this::revokeFamily);
    }

    public List<Map<String, Object>> organizations(UUID userId) {
        return db.query("SELECT o.id, o.slug, o.name, m.role FROM organizations o JOIN memberships m ON m.organization_id = o.id WHERE m.user_id = ? ORDER BY o.name",
                (rs, rowNum) -> Map.of("id", rs.getObject("id", UUID.class), "slug", rs.getString("slug"),
                        "name", rs.getString("name"), "role", rs.getString("role")), userId);
    }

    public List<Map<String, Object>> projects(UUID organizationId, UUID userId) {
        requireMembership(organizationId, userId, false);
        return db.query("SELECT id, slug, name FROM projects WHERE organization_id = ? ORDER BY name",
                (rs, rowNum) -> Map.of("id", rs.getObject("id", UUID.class), "slug", rs.getString("slug"),
                        "name", rs.getString("name")), organizationId);
    }

    @Transactional
    public Map<String, Object> createProject(UUID organizationId, UUID userId, String slug, String name) {
        requireMembership(organizationId, userId, true);
        UUID projectId = UUID.randomUUID();
        db.update("INSERT INTO projects (id, organization_id, slug, name) VALUES (?, ?, ?, ?)",
                projectId, organizationId, slug.trim().toLowerCase(), name.trim());
        for (String environment : List.of("development", "staging", "production")) {
            db.update("INSERT INTO environments (id, organization_id, project_id, name) VALUES (?, ?, ?, ?)",
                    UUID.randomUUID(), organizationId, projectId, environment);
        }
        audit(organizationId, userId, "project.created", "project", projectId);
        return Map.of("id", projectId, "organizationId", organizationId, "slug", slug.trim().toLowerCase(), "name", name.trim());
    }

    public List<Map<String, Object>> keys(UUID projectId, UUID userId) {
        UUID organizationId = projectOrganization(projectId);
        requireMembership(organizationId, userId, true);
        return db.query("SELECT id, prefix, name, created_at, expires_at, revoked_at FROM api_keys WHERE project_id = ? ORDER BY created_at DESC",
                (rs, rowNum) -> {
                    Map<String, Object> row = new java.util.LinkedHashMap<>();
                    row.put("id", rs.getObject("id", UUID.class));
                    row.put("prefix", rs.getString("prefix"));
                    row.put("name", rs.getString("name"));
                    row.put("createdAt", rs.getTimestamp("created_at").toInstant());
                    row.put("expiresAt", rs.getTimestamp("expires_at") == null ? null : rs.getTimestamp("expires_at").toInstant());
                    row.put("revokedAt", rs.getTimestamp("revoked_at") == null ? null : rs.getTimestamp("revoked_at").toInstant());
                    return row;
                }, projectId);
    }

    @Transactional
    public Map<String, Object> createKey(UUID projectId, UUID userId, String name) {
        UUID organizationId = projectOrganization(projectId);
        requireMembership(organizationId, userId, true);
        Map<String, Object> key = insertKey(projectId, organizationId, userId, name.trim());
        audit(organizationId, userId, "api_key.created", "api_key", (UUID) key.get("id"));
        return key;
    }

    @Transactional
    public Map<String, Object> rotateKey(UUID projectId, UUID keyId, UUID userId) {
        UUID organizationId = projectOrganization(projectId);
        requireMembership(organizationId, userId, true);
        List<String> names = db.query("SELECT name FROM api_keys WHERE id = ? AND project_id = ? AND revoked_at IS NULL FOR UPDATE",
                (rs, rowNum) -> rs.getString("name"), keyId, projectId);
        if (names.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "KEY_NOT_FOUND", "API key not found");
        }
        Map<String, Object> replacement = insertKey(projectId, organizationId, userId, names.getFirst());
        db.update("UPDATE api_keys SET expires_at = now() + INTERVAL '5 minutes' WHERE id = ?", keyId);
        audit(organizationId, userId, "api_key.rotated", "api_key", keyId);
        return replacement;
    }

    public UUID projectOrganization(UUID projectId) {
        List<UUID> ids = db.query("SELECT organization_id FROM projects WHERE id = ?",
                (rs, rowNum) -> rs.getObject("organization_id", UUID.class), projectId);
        if (ids.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "PROJECT_NOT_FOUND", "Project not found");
        }
        return ids.getFirst();
    }

    public void requireMembership(UUID organizationId, UUID userId, boolean admin) {
        List<String> roles = db.query("SELECT role FROM memberships WHERE organization_id = ? AND user_id = ?",
                (rs, rowNum) -> rs.getString("role"), organizationId, userId);
        if (roles.isEmpty() || (admin && !List.of("OWNER", "ADMIN").contains(roles.getFirst()))) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Access denied");
        }
    }

    public void requireIssueEditor(UUID organizationId, UUID userId) {
        List<String> roles = db.query("SELECT role FROM memberships WHERE organization_id = ? AND user_id = ?",
                (rs, rowNum) -> rs.getString("role"), organizationId, userId);
        if (roles.isEmpty() || "VIEWER".equals(roles.getFirst())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Access denied");
        }
    }

    private Session newSession(UUID userId, UUID familyId, UUID organizationId) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer("kestrel").subject(userId.toString())
                .issuedAt(now).expiresAt(now.plus(15, ChronoUnit.MINUTES)).build();
        String accessToken = jwtEncoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
        String refreshToken = randomToken();
        db.update("INSERT INTO refresh_tokens (id, user_id, token_hash, family_id, expires_at) VALUES (?, ?, ?, ?, ?)",
                UUID.randomUUID(), userId, sha256(refreshToken), familyId,
                java.sql.Timestamp.from(now.plus(30, ChronoUnit.DAYS)));
        return new Session(userId, organizationId, accessToken, refreshToken, 900);
    }

    private Map<String, Object> insertKey(UUID projectId, UUID organizationId, UUID userId, String name) {
        String key = "kst_" + randomToken();
        UUID id = UUID.randomUUID();
        String prefix = key.substring(0, 16);
        db.update("INSERT INTO api_keys (id, organization_id, project_id, prefix, key_hash, name, created_by) VALUES (?, ?, ?, ?, ?, ?, ?)",
                id, organizationId, projectId, prefix, sha256(key), name, userId);
        return Map.of("id", id, "prefix", prefix, "key", key, "name", name);
    }

    private void revokeFamily(UUID familyId) {
        db.update("UPDATE refresh_tokens SET revoked_at = now() WHERE family_id = ? AND revoked_at IS NULL", familyId);
    }

    private void audit(UUID organizationId, UUID actorId, String action, String resourceType, UUID resourceId) {
        db.update("INSERT INTO audit_logs (id, organization_id, actor_id, action, resource_type, resource_id) VALUES (?, ?, ?, ?, ?, ?)",
                UUID.randomUUID(), organizationId, actorId, action, resourceType, resourceId);
    }

    private static String randomToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    public record Session(UUID userId, UUID organizationId, String accessToken, String refreshToken, int expiresIn) {}
    private record UserRow(UUID id, String passwordHash) {}
    private record RefreshRow(UUID id, UUID userId, UUID familyId, Instant expiresAt, Instant usedAt, Instant revokedAt) {}
}
