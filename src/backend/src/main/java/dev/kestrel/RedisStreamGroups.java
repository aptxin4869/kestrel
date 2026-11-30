package dev.kestrel;

import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.core.StringRedisTemplate;

public final class RedisStreamGroups {
    private RedisStreamGroups() {}

    public static void createIfAbsent(StringRedisTemplate redis, String stream, String group) {
        try {
            redis.opsForStream().createGroup(stream, ReadOffset.from("0-0"), group);
        } catch (DataAccessException exception) {
            if (!isExistingGroup(exception)) throw exception;
        }
    }

    static boolean isExistingGroup(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause.getMessage() != null && cause.getMessage().contains("BUSYGROUP")) return true;
        }
        return false;
    }
}
