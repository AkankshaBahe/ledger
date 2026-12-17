package com.akanksha.ledger.service;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/** Fixed-window counter per client, in Redis when reachable, in memory otherwise. */
@Component
public class RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);
    private static final String PREFIX = "ledger:rate:";

    private record Window(long minute, AtomicLong count) {
    }

    private final StringRedisTemplate redis;
    private final Map<String, Window> fallback = new ConcurrentHashMap<>();
    private volatile boolean redisUsable = true;

    public RateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
        probe();
    }

    /**
     * Ask Redis whether it is actually there before reporting a mode. Without
     * this, /api/health claims "redis" until the first request fails, which is
     * untrue on a deployment that has no Redis at all.
     */
    private void probe() {
        try {
            redis.execute((org.springframework.data.redis.core.RedisCallback<String>) connection ->
                    connection.ping());
            redisUsable = true;
        } catch (RuntimeException unreachable) {
            redisUsable = false;
            log.info("No Redis at startup, using the in-process rate limiter: {}", unreachable.getMessage());
        }
    }

    public long increment(String client) {
        long minute = Instant.now().getEpochSecond() / 60;
        if (redisUsable) {
            try {
                String key = PREFIX + client + ":" + minute;
                Long count = redis.opsForValue().increment(key);
                if (count != null && count == 1L) {
                    redis.expire(key, java.time.Duration.ofMinutes(2));
                }
                return count == null ? 0 : count;
            } catch (RuntimeException unreachable) {
                redisUsable = false;
                log.warn("Redis rate limiting unavailable, using the in-process counter: {}", unreachable.getMessage());
            }
        }
        Window window = fallback.compute(client, (ignored, existing) ->
                existing != null && existing.minute() == minute ? existing : new Window(minute, new AtomicLong()));
        return window.count().incrementAndGet();
    }

    public String mode() {
        return redisUsable ? "redis" : "in-process";
    }
}
