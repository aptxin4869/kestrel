package dev.kestrel.logs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class LogSanitizerTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final LogSanitizer sanitizer = new LogSanitizer(mapper);

    @Test
    void removesSensitiveFieldsAtEveryDepth() throws Exception {
        JsonNode raw = mapper.readTree("""
                {"status":504,"Authorization":"Bearer old-secret","nested":{"api_key":"private","safe":"kept"},
                 "list":[{"password":"private","request_id":"req-1"}]}
                """);
        JsonNode clean = sanitizer.structured(raw);
        assertEquals(504, clean.get("status").intValue());
        assertFalse(clean.has("Authorization"));
        assertFalse(clean.get("nested").has("api_key"));
        assertEquals("kept", clean.get("nested").get("safe").textValue());
        assertFalse(clean.get("list").get(0).has("password"));
        assertEquals("req-1", clean.get("list").get(0).get("request_id").textValue());
    }

    @Test
    void masksSecretsInMessageAndTextValues() throws Exception {
        String clean = sanitizer.message("Authorization: Bearer abc123\npassword=hello token=xyz");
        assertFalse(clean.contains("abc123"));
        assertFalse(clean.contains("hello"));
        assertFalse(clean.contains("xyz"));
        assertTrue(clean.contains("[REDACTED]"));
        assertEquals("Bearer [REDACTED]", sanitizer.structured(mapper.readTree("{\"note\":\"Bearer abc123\"}"))
                .get("note").textValue());
    }
}
