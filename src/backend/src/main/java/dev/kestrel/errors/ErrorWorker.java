package dev.kestrel.errors;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.kestrel.RedisStreamGroups;
import jakarta.annotation.PostConstruct;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
public class ErrorWorker {
    private static final Logger LOG = LoggerFactory.getLogger(ErrorWorker.class);
    private static final String STREAM = ErrorIngestController.STREAM;
    private static final String GROUP = "kestrel-error-writers-v1";
    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;
    private final ErrorIssueService issues;
    private final ClickHouseErrorStore store;

    public ErrorWorker(StringRedisTemplate redis, ObjectMapper mapper, ErrorIssueService issues, ClickHouseErrorStore store) {
        this.redis = redis;
        this.mapper = mapper;
        this.issues = issues;
        this.store = store;
    }

    @PostConstruct
    void createGroup() {
        RedisStreamGroups.createIfAbsent(redis, STREAM, GROUP);
    }

    @Scheduled(fixedDelay = 1000)
    public void poll() {
        try {
            List<MapRecord<String, Object, Object>> records = redis.opsForStream().read(
                    Consumer.from(GROUP, "worker-1"), StreamReadOptions.empty().count(10), StreamOffset.create(STREAM, ReadOffset.from("0-0")));
            if (records == null || records.isEmpty()) records = redis.opsForStream().read(
                    Consumer.from(GROUP, "worker-1"), StreamReadOptions.empty().count(10), StreamOffset.create(STREAM, ReadOffset.lastConsumed()));
            if (records == null) return;
            for (var record : records) process(record);
        } catch (DataAccessException exception) {
            LOG.warn("Redis error queue is unavailable");
        }
    }

    private void process(MapRecord<String, Object, Object> record) {
        String payload = record.getValue().get("payload") instanceof String value ? value : "";
        try {
            ErrorContracts.QueuedBatch batch = mapper.readValue(payload, ErrorContracts.QueuedBatch.class);
            for (ErrorContracts.Stored event : batch.events()) {
                UUID issueId = issues.record(event);
                if (!issues.stored(event)) {
                    store.insert(event, issueId);
                    issues.markStored(event);
                }
            }
            acknowledge(record);
        } catch (Exception exception) {
            String key = "kestrel:error:attempts:" + record.getId();
            Long attempts = redis.opsForValue().increment(key);
            redis.expire(key, Duration.ofDays(7));
            if (attempts != null && attempts >= 5) {
                redis.opsForStream().add("kestrel:errors:dead:v1", Map.of("payload", payload, "code", "PROCESSING_FAILED"));
                acknowledge(record);
                LOG.error("Error batch {} moved to dead-letter stream", record.getId());
            } else LOG.warn("Error batch {} failed, attempt {}", record.getId(), attempts);
        }
    }

    private void acknowledge(MapRecord<String, Object, Object> record) {
        redis.opsForStream().acknowledge(STREAM, GROUP, record.getId());
        redis.opsForStream().delete(STREAM, record.getId());
        redis.delete("kestrel:error:attempts:" + record.getId());
    }
}
