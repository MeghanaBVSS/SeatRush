package com.seatrush.waitingroom;

import com.seatrush.common.ApiException;
import com.seatrush.common.SeatRushProperties;
import com.seatrush.events.Event;
import com.seatrush.events.EventService;
import com.seatrush.inventory.SeatMapService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class WaitingRoomService {
    public enum State { NOT_REQUIRED, NOT_JOINED, WAITING, ADMITTED, SOLD_OUT }

    public record Status(State state, long position, long queueLength, long activeSessions, Long estimatedWaitSeconds,
                         String admissionToken, Instant admittedUntil, Long pollAfterMs) {
        static Status of(State state) {
            return new Status(state, 0, 0, 0, null, null, null, null);
        }
    }

    public record Stats(UUID eventId, String title, long waiting, long active, int maxActive, int ratePerMinute,
                        long admittedTotal, long peakActive, long averageWaitMs) {}

    private record CachedEvent(long at, Event event) {}

    private static final long EVENT_CACHE_MS = 2_000;

    private final StringRedisTemplate redis;
    private final EventService events;
    private final SeatMapService seats;
    private final AdmissionTokens tokens;
    private final SeatRushProperties props;
    private final Map<UUID, CachedEvent> eventCache = new ConcurrentHashMap<>();

    public Status join(UUID eventId, UUID userId) {
        Event event = events.requireOnSale(eventId);
        if (!event.isWaitingRoom()) {
            return Status.of(State.NOT_REQUIRED);
        }
        if (seats.soldOut(eventId)) {
            return Status.of(State.SOLD_OUT);
        }
        redis.execute(WaitingRoomScripts.JOIN, keys(eventId), userId.toString(), now());
        return status(eventId, userId);
    }

    public Status status(UUID eventId, UUID userId) {
        Event event = cached(eventId);
        if (!event.isWaitingRoom()) {
            return Status.of(State.NOT_REQUIRED);
        }
        List<?> r = redis.execute(WaitingRoomScripts.STATUS, keys(eventId), userId.toString(), now(),
                String.valueOf(props.waitingRoom().sessionTtl().toMillis()), UUID.randomUUID().toString());
        String state = (String) r.get(0);
        long position = number(r, 1);
        long waiting = number(r, 2);
        long active = number(r, 3);
        if (state.equals("ADMITTED")) {
            Instant until = Instant.ofEpochMilli(number(r, 4));
            return new Status(State.ADMITTED, 0, waiting, active, 0L,
                    tokens.issue(eventId, userId, (String) r.get(5), until), until, null);
        }
        if (seats.soldOut(eventId)) {
            leave(eventId, userId);
            return Status.of(State.SOLD_OUT);
        }
        if (state.equals("NONE")) {
            return new Status(State.NOT_JOINED, 0, waiting, active, null, null, null, null);
        }
        long recent = number(r, 6);
        long waited = number(r, 7);
        // The configured rate only means something while there is room inside, and measurements need a minute to settle.
        boolean measured = active >= event.getMaxActiveSessions() || (waited > 60_000 && recent > 0);
        double perSecond = (measured ? recent : event.getAdmissionRatePerMin()) / 60.0;
        Long estimate = perSecond > 0 ? (long) Math.ceil(position / perSecond) : null; // null: nobody has left yet
        return new Status(State.WAITING, position, waiting, active, estimate, null, null,
                // Far back, asking often gains nothing. 10,000 people in line cost about 1,000 requests a second this way.
                Math.min(15_000, 1_500 + position * 4));
    }

    public void leave(UUID eventId, UUID userId) {
        redis.execute(WaitingRoomScripts.LEAVE, keys(eventId), userId.toString());
    }

    /** Server-side gate in front of reservations. The client cannot skip it by calling the API directly. */
    public void requireAdmission(Event event, UUID userId, String token) {
        if (!event.isWaitingRoom()) {
            return;
        }
        String session = tokens.verify(token, event.getId(), userId);
        if (session == null) {
            throw notAdmitted();
        }
        try {
            List<String> keys = keys(event.getId());
            Double expiry = redis.opsForZSet().score(keys.get(1), userId.toString());
            Object current = redis.opsForHash().get(keys.get(3), userId.toString());
            if (expiry == null || expiry <= System.currentTimeMillis() || !session.equals(current)) {
                throw notAdmitted();
            }
        } catch (DataAccessException e) {
            // The signature and expiry still hold; only early revocation cannot be checked during a Redis outage.
            log.warn("Redis unavailable, accepting admission on token signature alone");
        }
    }

    /** Frees the session after a purchase so the next customer can come in. */
    public void release(UUID eventId, UUID userId) {
        try {
            leave(eventId, userId);
        } catch (DataAccessException e) {
            log.warn("Could not release admission session; it will expire on its own");
        }
    }

    @Scheduled(fixedDelay = 500)
    void admitAll() {
        for (Event event : events.withActiveWaitingRoom()) {
            try {
                admit(event);
            } catch (DataAccessException e) {
                log.warn("Admission skipped for {}: {}", event.getSlug(), e.getMessage());
            }
        }
    }

    /** Safe to run on every instance: the script checks rate and capacity atomically. */
    public long admit(Event event) {
        long window = props.waitingRoom().disconnectAfter().toMillis();
        Long n = redis.execute(WaitingRoomScripts.ADMIT, keys(event.getId()), now(), String.valueOf(window),
                String.valueOf(event.getAdmissionRatePerMin()), String.valueOf(event.getMaxActiveSessions()),
                String.valueOf(window));
        return n == null ? 0 : n;
    }

    /** Drops everything Redis knows about an event that no longer exists. */
    public void forget(UUID eventId) {
        redis.delete(keys(eventId));
    }

    public List<Stats> stats() {
        return events.withActiveWaitingRoom().stream().map(this::stats).toList();
    }

    public Stats stats(Event e) {
        List<String> k = keys(e.getId());
        Map<Object, Object> s = redis.opsForHash().entries(k.get(6));
        long admitted = Long.parseLong((String) s.getOrDefault("admitted", "0"));
        double waited = Double.parseDouble((String) s.getOrDefault("waitedMs", "0"));
        Long waiting = redis.opsForZSet().zCard(k.get(0));
        Long active = redis.opsForZSet().count(k.get(1), System.currentTimeMillis(), Double.POSITIVE_INFINITY);
        return new Stats(e.getId(), e.getTitle(), waiting == null ? 0 : waiting, active == null ? 0 : active,
                e.getMaxActiveSessions(), e.getAdmissionRatePerMin(), admitted,
                Long.parseLong((String) s.getOrDefault("peakActive", "0")), admitted == 0 ? 0 : Math.round(waited / admitted));
    }

    private Event cached(UUID eventId) {
        long now = System.currentTimeMillis();
        CachedEvent c = eventCache.get(eventId);
        if (c == null || now - c.at() > EVENT_CACHE_MS) {
            c = new CachedEvent(now, events.require(eventId));
            eventCache.put(eventId, c);
        }
        return c.event();
    }

    private static ApiException notAdmitted() {
        return new ApiException(HttpStatus.FORBIDDEN, "NOT_ADMITTED", "Join the waiting room to choose seats for this event");
    }

    private static String now() {
        return String.valueOf(System.currentTimeMillis());
    }

    private static long number(List<?> row, int i) {
        return Long.parseLong((String) row.get(i));
    }

    static List<String> keys(UUID eventId) {
        return Stream.of("queue", "active", "seen", "sessions", "joined", "bucket", "stats", "seq")
                .map(k -> "wr:{" + eventId + "}:" + k).toList();
    }
}
