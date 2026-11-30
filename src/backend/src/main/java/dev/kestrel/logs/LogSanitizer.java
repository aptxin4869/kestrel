package dev.kestrel.logs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.kestrel.identity.ApiException;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
public class LogSanitizer {
    private static final Set<String> SENSITIVE = Set.of("password", "passwd", "secret", "token", "accesstoken",
            "refreshtoken", "apikey", "xapikey", "authorization", "cookie", "setcookie", "clientsecret",
            "privatekey", "sessionid", "jwt");
    private static final Pattern HEADER = Pattern.compile("(?im)^(authorization|cookie|set-cookie)\\s*:\\s*.*$");
    private static final Pattern KEY_VALUE = Pattern.compile("(?i)\\b(password|passwd|token|secret|api[_-]?key|authorization|cookie)\\s*[:=]\\s*(?:Bearer\\s+)?([^\\s,;]+)");
    private static final Pattern BEARER = Pattern.compile("(?i)\\bBearer\\s+[A-Za-z0-9._~+/-]+={0,2}");
    private final ObjectMapper mapper;

    public LogSanitizer(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public String message(String raw) {
        String masked = HEADER.matcher(raw).replaceAll("$1: [REDACTED]");
        masked = KEY_VALUE.matcher(masked).replaceAll("$1=[REDACTED]");
        return BEARER.matcher(masked).replaceAll("Bearer [REDACTED]");
    }

    public JsonNode structured(JsonNode raw) {
        if (raw == null || raw.isNull()) return mapper.createObjectNode();
        if (!raw.isObject()) throw invalid();
        return sanitize(raw, 0);
    }

    private JsonNode sanitize(JsonNode raw, int depth) {
        if (depth > 4) throw invalid();
        if (raw.isObject()) {
            if (raw.size() > 64) throw invalid();
            ObjectNode clean = mapper.createObjectNode();
            raw.fields().forEachRemaining(entry -> {
                String normalized = entry.getKey().replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
                if (!SENSITIVE.contains(normalized)) clean.set(entry.getKey(), sanitize(entry.getValue(), depth + 1));
            });
            return clean;
        }
        if (raw.isArray()) {
            if (raw.size() > 64) throw invalid();
            ArrayNode clean = mapper.createArrayNode();
            raw.forEach(value -> clean.add(sanitize(value, depth + 1)));
            return clean;
        }
        if (raw.isTextual()) {
            if (raw.textValue().length() > 4096) throw invalid();
            return mapper.getNodeFactory().textNode(message(raw.textValue()));
        }
        if (raw.isNumber() || raw.isBoolean() || raw.isNull()) return raw;
        throw invalid();
    }

    private ApiException invalid() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ATTRIBUTES", "Invalid structured log attributes");
    }
}
