package com.akanksha.ledger.service;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Remembers idempotency keys for a short while, so an obvious repeat is answered
 * without touching the database.
 *
 * Redis is the shared cache when it is reachable; when it is not, an in-process
 * map takes over and the service keeps working, just without sharing between
 * instances. That is a deliberate trade for a demo that must run on a free tier
 * with no Redis: the database unique index is still the real guarantee, and the
 * cache is only a fast path.
 */
@Component
public class IdempotencyCache {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyCache.class);
    private static final Duration TTL = Duration.ofHours(24);
    private static final String PREFIX = "ledger:idem:";

    private final StringRedisTemplate redis;
    private final Map<String, String> fallback = new ConcurrentHashMap<>();
    private volatile boolean redisUsable = true;

    public IdempotencyCache(StringRedisTemplate redis) {
        this.redis = redis;
        probe();
    }

    /**
     * Ask Redis whether it is actually there before reporting a mode, so
     * /api/health describes the cache in use rather than the one we hoped for.
     */
    private void probe() {
        try {
            redis.execute((org.springframework.data.redis.core.RedisCallback<String>) connection ->
                    connection.ping());
            redisUsable = true;
        } catch (RuntimeException unreachable) {
            redisUsable = false;
            log.info("No Redis at startup, using the in-process idempotency cache: {}", unreachable.getMessage());
        }
    }

    public Optional<String> lookup(String key) {
        if (redisUsable) {
            try {
                String found = redis.opsForValue().get(PREFIX + key);
                return Optional.ofNullable(found);
            } catch (RuntimeException unreachable) {
                disable("lookup", unreachable);
            }
        }
        return Optional.ofNullable(fallback.get(key));
    }

    public void remember(String key, String transferId) {
        if (redisUsable) {
            try {
                redis.opsForValue().set(PREFIX + key, transferId, TTL);
                return;
            } catch (RuntimeException unreachable) {
                disable("remember", unreachable);
            }
        }
        fallback.put(key, transferId);
    }

    public String mode() {
        return redisUsable ? "redis" : "in-process";
    }

    private void disable(String operation, RuntimeException error) {
        redisUsable = false;
        log.warn("Redis {} failed, falling back to the in-process cache: {}", operation, error.getMessage());
    }
}
