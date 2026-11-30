package dev.kestrel;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisSystemException;

class RedisStreamGroupsTest {
    @Test
    void recognizesExistingGroupInNestedRedisException() {
        var exception = new RedisSystemException("Error in execution",
                new IllegalStateException("BUSYGROUP Consumer Group name already exists"));
        assertTrue(RedisStreamGroups.isExistingGroup(exception));
    }

    @Test
    void propagatesOtherRedisFailures() {
        var exception = new RedisSystemException("Error in execution",
                new IllegalStateException("NOAUTH Authentication required"));
        assertFalse(RedisStreamGroups.isExistingGroup(exception));
    }
}
