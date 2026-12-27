package com.seatrush.common;

import java.time.Duration;
import java.util.Map;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/** Fixed-window counters in Redis, with a per-instance fallback so a Redis outage never removes the limit. */
@Slf4j
@Component
@RequiredArgsConstructor
public class RateLimiter {
    private static final RedisScript<Long> INCREMENT = RedisScript.of("""
            local n = redis.call('INCR', KEYS[1])
            if n == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
            return n""", Long.class);
    private static final int MAX_LOCAL_KEYS = 50_000;

    private record Window(long count, long endsAt) {}

    private final StringRedisTemplate redis;
    private final Breakers breakers;
    private final Map<String, Window> local = new ConcurrentHashMap<>();

    public long increment(String key, Duration window) {
        try {
            Long n = breakers.redis(() -> redis.execute(INCREMENT, List.of("rl:" + key), String.valueOf(window.toMillis())));
            return n == null ? 1 : n;
        } catch (DataAccessException e) {
            log.debug("Redis unavailable, rate limiting locally");
            long now = System.currentTimeMillis();
            if (local.size() > MAX_LOCAL_KEYS) {
                local.values().removeIf(w -> w.endsAt() < now);
            }
            return local.compute(key, (k, w) -> w == null || w.endsAt() < now
                    ? new Window(1, now + window.toMillis()) : new Window(w.count() + 1, w.endsAt())).count();
        }
    }

    public long current(String key) {
        try {
            String n = breakers.redis(() -> redis.opsForValue().get("rl:" + key));
            return n == null ? 0 : Long.parseLong(n);
        } catch (DataAccessException e) {
            Window w = local.get(key);
            return w == null || w.endsAt() < System.currentTimeMillis() ? 0 : w.count();
        }
    }

    public void reset(String key) {
        local.remove(key);
        try {
            breakers.redis(() -> redis.delete("rl:" + key));
        } catch (DataAccessException e) {
            log.warn("Redis unavailable, could not reset limiter");
        }
    }
}
