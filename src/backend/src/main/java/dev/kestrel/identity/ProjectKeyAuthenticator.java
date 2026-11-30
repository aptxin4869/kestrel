package dev.kestrel.identity;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class ProjectKeyAuthenticator {
    private final JdbcTemplate db;

    public ProjectKeyAuthenticator(JdbcTemplate db) {
        this.db = db;
    }

    public ProjectScope authenticateLogs(String authorization) {
        return authenticate(authorization, "ingest:logs");
    }

    public ProjectScope authenticateEvents(String authorization) {
        return authenticate(authorization, "ingest:events");
    }

    private ProjectScope authenticate(String authorization, String requiredScope) {
        if (authorization == null || !authorization.startsWith("Kestrel ")) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_API_KEY", "Invalid project API key");
        }
        String rawKey = authorization.substring("Kestrel ".length());
        if (!rawKey.startsWith("kst_") || rawKey.length() != 47) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_API_KEY", "Invalid project API key");
        }
        List<KeyRow> rows = db.query("SELECT organization_id, project_id, key_hash, expires_at, revoked_at, scopes FROM api_keys WHERE prefix = ?",
                (rs, rowNum) -> new KeyRow(rs.getObject("organization_id", UUID.class),
                        rs.getObject("project_id", UUID.class), rs.getString("key_hash"),
                        rs.getTimestamp("expires_at") == null ? null : rs.getTimestamp("expires_at").toInstant(),
                        rs.getTimestamp("revoked_at") == null ? null : rs.getTimestamp("revoked_at").toInstant(),
                        (String[]) rs.getArray("scopes").getArray()),
                rawKey.substring(0, 16));
        if (rows.isEmpty()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_API_KEY", "Invalid project API key");
        }
        KeyRow key = rows.getFirst();
        boolean validHash = MessageDigest.isEqual(IdentityService.sha256(rawKey).getBytes(StandardCharsets.US_ASCII),
                key.hash().getBytes(StandardCharsets.US_ASCII));
        if (!validHash || key.revokedAt() != null || key.expiresAt() != null && !key.expiresAt().isAfter(Instant.now())
                || !Arrays.asList(key.scopes()).contains(requiredScope)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_API_KEY", "Invalid project API key");
        }
        return new ProjectScope(key.organizationId(), key.projectId());
    }

    public record ProjectScope(UUID organizationId, UUID projectId) {}
    private record KeyRow(UUID organizationId, UUID projectId, String hash, Instant expiresAt, Instant revokedAt,
            String[] scopes) {}
}
