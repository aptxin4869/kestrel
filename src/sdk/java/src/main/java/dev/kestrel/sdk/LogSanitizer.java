package dev.kestrel.sdk;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

final class LogSanitizer {
    private static final Set<String> SENSITIVE = Set.of("password", "passwd", "secret", "token", "accesstoken",
            "refreshtoken", "apikey", "xapikey", "authorization", "cookie", "setcookie", "clientsecret",
            "privatekey", "sessionid", "jwt");
    private static final Pattern HEADER = Pattern.compile("(?im)^(authorization|cookie|set-cookie)\\s*:\\s*.*$");
    private static final Pattern KEY_VALUE = Pattern.compile("(?i)\\b(password|passwd|token|secret|api[_-]?key|authorization|cookie)"
            + "\\s*[:=]\\s*(?:Bearer\\s+)?([^\\s,;]+)");
    private static final Pattern BEARER = Pattern.compile("(?i)\\bBearer\\s+[A-Za-z0-9._~+/-]+={0,2}");

    private LogSanitizer() {}

    static String message(String raw) {
        String masked = HEADER.matcher(raw).replaceAll("$1: [REDACTED]");
        masked = KEY_VALUE.matcher(masked).replaceAll("$1=[REDACTED]");
        return BEARER.matcher(masked).replaceAll("Bearer [REDACTED]");
    }

    static Map<String, Object> structured(Map<String, ?> raw) {
        if (raw == null) return Map.of();
        @SuppressWarnings("unchecked")
        Map<String, Object> clean = (Map<String, Object>) scrub(raw, 0);
        return clean;
    }

    private static Object scrub(Object value, int depth) {
        if (depth > 4) throw new IllegalArgumentException("structured data exceeds maximum depth");
        if (value == null || value instanceof Boolean || value instanceof Integer || value instanceof Long
                || value instanceof Short || value instanceof Byte || value instanceof java.math.BigDecimal
                || value instanceof java.math.BigInteger) return value;
        if (value instanceof Double number) {
            if (!Double.isFinite(number)) throw new IllegalArgumentException("number must be finite");
            return number;
        }
        if (value instanceof Float number) {
            if (!Float.isFinite(number)) throw new IllegalArgumentException("number must be finite");
            return number;
        }
        if (value instanceof String text) {
            if (text.length() > 4096) throw new IllegalArgumentException("structured value is too long");
            return message(text);
        }
        if (value instanceof Map<?, ?> map) {
            if (map.size() > 64) throw new IllegalArgumentException("structured object is too large");
            Map<String, Object> clean = new LinkedHashMap<>();
            for (var entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key)) throw new IllegalArgumentException("structured keys must be strings");
                String normalized = key.replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
                if (!SENSITIVE.contains(normalized)) clean.put(key, scrub(entry.getValue(), depth + 1));
            }
            return clean;
        }
        if (value instanceof List<?> list) {
            if (list.size() > 64) throw new IllegalArgumentException("structured array is too large");
            List<Object> clean = new ArrayList<>(list.size());
            for (Object item : list) clean.add(scrub(item, depth + 1));
            return clean;
        }
        throw new IllegalArgumentException("structured value must be JSON compatible");
    }
}
