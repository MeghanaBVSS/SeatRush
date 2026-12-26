package com.seatrush.inventory;

import com.seatrush.common.SeatRushProperties;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Repairs Redis so that it matches PostgreSQL. It never changes PostgreSQL. */
@Slf4j
@Component
@RequiredArgsConstructor
public class HoldReconciler {
    /** Claims younger than this may belong to a transaction that has not committed yet. */
    private static final Duration IN_FLIGHT = Duration.ofSeconds(20);

    public record Result(int orphansRemoved, int claimsRestored) {}

    private record Held(UUID eventId, long id, UUID reservationId, long remainingMs) {}

    private final SeatHoldCache cache;
    private final JdbcClient jdbc;
    private final SeatRushProperties props;

    @Scheduled(fixedDelay = 30_000, initialDelay = 15_000)
    void scheduled() {
        try {
            Result r = reconcile(IN_FLIGHT);
            if (r.orphansRemoved() + r.claimsRestored() > 0) {
                log.info("Seat claims reconciled: {}", r);
            }
        } catch (DataAccessException e) {
            log.warn("Seat claim reconciliation skipped: {}", e.getMessage());
        }
    }

    public Result reconcile(Duration grace) {
        List<Held> held = jdbc.sql("""
                SELECT s.event_id, s.id, s.reservation_id,
                       (extract(epoch FROM r.expires_at - now()) * 1000)::bigint AS remaining_ms
                FROM event_seats s JOIN reservations r ON r.id = s.reservation_id
                WHERE s.status = 'HELD' AND r.status = 'ACTIVE' AND r.expires_at > now()""").query(Held.class).list();
        Map<String, Held> expected = new HashMap<>();
        held.forEach(h -> expected.put(SeatHoldCache.key(h.eventId(), h.id()), h));

        int removed = 0;
        List<String> present;
        try (var keys = cache.scan()) {
            present = keys.toList();
        }
        for (String key : present) {
            String owner = cache.redis().opsForValue().get(key);
            Long ttl = cache.redis().getExpire(key, java.util.concurrent.TimeUnit.MILLISECONDS);
            Held truth = expected.get(key);
            boolean matches = truth != null && truth.reservationId().toString().equals(owner);
            boolean settled = ttl != null && ttl < props.reservations().hold().minus(grace).toMillis();
            if (owner != null && !matches && settled) {
                int colon = key.lastIndexOf(':');
                UUID event = UUID.fromString(key.substring(SeatHoldCache.PREFIX.length(), colon - 1));
                cache.release(event, List.of(Long.parseLong(key.substring(colon + 1))), UUID.fromString(owner));
                removed++;
            }
        }
        int restored = 0;
        for (Map.Entry<String, Held> e : expected.entrySet()) {
            Held h = e.getValue();
            if (h.remainingMs() > 0 && Boolean.TRUE.equals(cache.redis().opsForValue()
                    .setIfAbsent(e.getKey(), h.reservationId().toString(), Duration.ofMillis(h.remainingMs())))) {
                restored++;
            }
        }
        return new Result(removed, restored);
    }
}
