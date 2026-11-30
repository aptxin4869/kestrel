package dev.kestrel.logs;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.kestrel.RedisStreamGroups;
import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "kestrel.role", havingValue = "worker")
public class LogWorker {
    private static final Logger LOG = LoggerFactory.getLogger(LogWorker.class);
    private static final String STREAM = LogIngestController.STREAM;
    private static final String GROUP = "kestrel-log-writers-v1";
    private static final String CONSUMER = "worker-1";
    private static final String DEAD_LETTER = "kestrel:logs:dead:v1";
    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final ClickHouseLogStore store;

    public LogWorker(StringRedisTemplate redis, ObjectMapper mapper, ClickHouseLogStore store) {
        this.redis = redis;
        this.mapper = mapper;
        this.store = store;
    }

    @PostConstruct
    void createGroup() {
        RedisStreamGroups.createIfAbsent(redis, STREAM, GROUP);
    }

    @Scheduled(fixedDelay = 1000)
    public void poll() {
        try {
            List<MapRecord<String, Object, Object>> records = read(ReadOffset.from("0-0"));
            if (records == null || records.isEmpty()) records = read(ReadOffset.lastConsumed());
            if (records == null) return;
            for (MapRecord<String, Object, Object> record : records) process(record);
        } catch (DataAccessException exception) {
            LOG.warn("Redis log queue is unavailable");
        }
    }

    private List<MapRecord<String, Object, Object>> read(ReadOffset offset) {
        return redis.opsForStream().read(Consumer.from(GROUP, CONSUMER), StreamReadOptions.empty().count(10),
                StreamOffset.create(STREAM, offset));
    }

    private void process(MapRecord<String, Object, Object> record) {
        Object value = record.getValue().get("payload");
        if (!(value instanceof String payload)) {
            fail(record, "", "INVALID_QUEUE_RECORD");
            return;
        }
        try {
            LogContracts.QueuedBatch batch = mapper.readValue(payload, LogContracts.QueuedBatch.class);
            List<LogContracts.Stored> fresh = new ArrayList<>();
            for (LogContracts.Stored event : batch.events()) {
                if (!Boolean.TRUE.equals(redis.hasKey(doneKey(event)))) fresh.add(event);
            }
            if (!fresh.isEmpty()) {
                store.insert(fresh);
                for (LogContracts.Stored event : fresh) {
                    redis.opsForValue().set(doneKey(event), "1", Duration.ofDays(30));
                }
            }
            acknowledge(record);
        } catch (IOException | RuntimeException exception) {
            fail(record, payload, "STORAGE_FAILED");
        }
    }

    private void fail(MapRecord<String, Object, Object> record, String payload, String code) {
        String attemptsKey = "kestrel:log:attempts:" + record.getId();
        Long attempts = redis.opsForValue().increment(attemptsKey);
        redis.expire(attemptsKey, Duration.ofDays(7));
        if (attempts != null && attempts >= 5) {
            redis.opsForStream().add(DEAD_LETTER, Map.of("payload", payload, "code", code));
            acknowledge(record);
            LOG.error("Log batch {} moved to dead-letter stream after {} attempts", record.getId(), attempts);
        } else {
            LOG.warn("Log batch {} failed, attempt {}", record.getId(), attempts);
        }
    }

    private void acknowledge(MapRecord<String, Object, Object> record) {
        redis.opsForStream().acknowledge(STREAM, GROUP, record.getId());
        redis.opsForStream().delete(STREAM, record.getId());
        redis.delete("kestrel:log:attempts:" + record.getId());
    }

    private static String doneKey(LogContracts.Stored event) {
        return "kestrel:log:done:" + event.projectId() + ":" + event.id();
    }
}
