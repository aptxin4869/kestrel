package dev.kestrel.logging;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.LayoutBase;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

public final class JsonLogLayout extends LayoutBase<ILoggingEvent> {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Pattern SECRET = Pattern.compile("(?i)\\b(password|passwd|token|secret|api[_-]?key|authorization|cookie)"
            + "\\s*[:=]\\s*(?:Bearer\\s+)?([^\\s,;]+)");
    private static final Pattern BEARER = Pattern.compile("(?i)\\bBearer\\s+[A-Za-z0-9._~+/-]+={0,2}");

    @Override
    public String doLayout(ILoggingEvent event) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("timestamp", Instant.ofEpochMilli(event.getTimeStamp()).toString());
        row.put("level", event.getLevel().toString());
        row.put("logger", event.getLoggerName());
        row.put("thread", event.getThreadName());
        row.put("message", scrub(event.getFormattedMessage()));
        Map<String, String> mdc = event.getMDCPropertyMap();
        String requestId = mdc == null ? null : mdc.get("requestId");
        if (requestId != null) row.put("requestId", requestId);
        IThrowableProxy throwable = event.getThrowableProxy();
        if (throwable != null) {
            row.put("exceptionType", throwable.getClassName());
            row.put("exceptionMessage", scrub(throwable.getMessage()));
            List<String> frames = new ArrayList<>();
            var stack = throwable.getStackTraceElementProxyArray();
            if (stack != null) {
                for (var frame : stack) {
                    if (frames.size() == 20) break;
                    frames.add(frame.getSTEAsString());
                }
            }
            row.put("stackFrames", frames);
        }
        try {
            return MAPPER.writeValueAsString(row) + System.lineSeparator();
        } catch (JsonProcessingException exception) {
            return "{\"level\":\"ERROR\",\"message\":\"Log serialization failed\"}" + System.lineSeparator();
        }
    }

    private static String scrub(String raw) {
        if (raw == null) return "";
        String masked = SECRET.matcher(raw).replaceAll("$1=[REDACTED]");
        return BEARER.matcher(masked).replaceAll("Bearer [REDACTED]");
    }
}
