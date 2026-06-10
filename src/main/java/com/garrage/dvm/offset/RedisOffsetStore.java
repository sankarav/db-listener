package com.garrage.dvm.offset;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.sql.Timestamp;

/**
 * Persists the committed offset in Redis as a plain string value.
 *
 * <p>Redis key: {@code dvm:offset:<key>}
 * Value: epoch milliseconds as a string.
 *
 * <p>Requires {@code spring-data-redis} and a configured {@link StringRedisTemplate}.
 */
public class RedisOffsetStore implements OffsetStore {

    private static final Logger log = LoggerFactory.getLogger(RedisOffsetStore.class);
    private static final String KEY_PREFIX = "dvm:offset:";

    private final StringRedisTemplate redis;

    public RedisOffsetStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public Timestamp load(String key) {
        String value = redis.opsForValue().get(KEY_PREFIX + key);
        if (value == null) {
            return null;
        }
        try {
            return new Timestamp(Long.parseLong(value));
        } catch (NumberFormatException e) {
            log.warn("DVMListener [{}]: unreadable Redis offset '{}', starting from epoch", key, value);
            return null;
        }
    }

    @Override
    public void save(String key, Timestamp timestamp) {
        try {
            redis.opsForValue().set(KEY_PREFIX + key, String.valueOf(timestamp.getTime()));
        } catch (Exception e) {
            log.error("DVMListener [{}]: failed to persist offset to Redis", key, e);
        }
    }
}
