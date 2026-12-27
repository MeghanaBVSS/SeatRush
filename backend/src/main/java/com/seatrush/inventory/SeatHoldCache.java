package com.seatrush.inventory;

import com.seatrush.common.Breakers;
import com.seatrush.common.Faults;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Fast all-or-nothing seat claims in Redis. They absorb most of a rush before it reaches PostgreSQL.
 * They are an optimisation only: when Redis is down, claims are granted and the database decides.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SeatHoldCache {
    // Hash tags keep all keys of one event in the same cluster slot, so the scripts stay atomic on a cluster.
    static final String PREFIX = "hold:{";
    private static final RedisScript<Long> CLAIM = RedisScript.of("""
            for i = 1, #KEYS do
              local owner = redis.call('GET', KEYS[i])
              if owner and owner ~= ARGV[1] then return 0 end
            end
            for i = 1, #KEYS do redis.call('SET', KEYS[i], ARGV[1], 'PX', ARGV[2]) end
            return 1""", Long.class);
    private static final RedisScript<Long> RELEASE = RedisScript.of("""
            local n = 0
            for i = 1, #KEYS do
              if redis.call('GET', KEYS[i]) == ARGV[1] then n = n + redis.call('DEL', KEYS[i]) end
            end
            return n""", Long.class);

    private final StringRedisTemplate redis;
    private final Breakers breakers;
    private final Faults faults;

    /** False only when another reservation owns at least one of the seats. */
    public boolean claim(UUID eventId, List<Long> seatIds, UUID reservationId, Duration ttl) {
        try {
            if (faults.on(Faults.Kind.REDIS_DOWN, eventId)) {
                throw new RedisConnectionFailureException("Lab fault");
            }
            Long ok = breakers.redis(() -> redis.execute(CLAIM, keys(eventId, seatIds), reservationId.toString(), String.valueOf(ttl.toMillis())));
            return ok == null || ok == 1;
        } catch (DataAccessException e) {
            log.debug("Redis unavailable, falling back to PostgreSQL seat locking");
            return true;
        }
    }

    /** Deletes only claims owned by this reservation. */
    public void release(UUID eventId, List<Long> seatIds, UUID reservationId) {
        if (seatIds.isEmpty()) {
            return;
        }
        try {
            breakers.redis(() -> redis.execute(RELEASE, keys(eventId, seatIds), reservationId.toString()));
        } catch (DataAccessException e) {
            log.warn("Redis unavailable, claims for {} will expire on their own", reservationId);
        }
    }

    static String key(UUID eventId, long seatId) {
        return PREFIX + eventId + "}:" + seatId;
    }

    private static List<String> keys(UUID eventId, List<Long> seatIds) {
        return seatIds.stream().map(id -> key(eventId, id)).toList();
    }

    /** All current claims, for reconciliation. */
    Stream<String> scan() {
        return redis.scan(org.springframework.data.redis.core.ScanOptions.scanOptions().match(PREFIX + "*").count(500).build()).stream();
    }

    StringRedisTemplate redis() {
        return redis;
    }
}
