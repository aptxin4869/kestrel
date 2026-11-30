package dev.kestrel.logging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JsonLogLayoutTest {
    @Test
    void writesJsonWithRequestIdAndMasksSecrets() throws Exception {
        ILoggingEvent event = mock(ILoggingEvent.class);
        when(event.getTimeStamp()).thenReturn(1_732_924_800_000L);
        when(event.getLevel()).thenReturn(Level.INFO);
        when(event.getLoggerName()).thenReturn("dev.kestrel.Test");
        when(event.getThreadName()).thenReturn("test-thread");
        when(event.getFormattedMessage()).thenReturn("request failed password=private-token");
        when(event.getMDCPropertyMap()).thenReturn(Map.of("requestId", "req-test"));
        var row = new ObjectMapper().readTree(new JsonLogLayout().doLayout(event));
        assertEquals("INFO", row.path("level").asText());
        assertEquals("req-test", row.path("requestId").asText());
        assertFalse(row.path("message").asText().contains("private-token"));
    }
}
