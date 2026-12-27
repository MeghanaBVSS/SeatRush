package com.seatrush.inventory;

import com.seatrush.common.ApiException;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Authoritative seat state changes. Every method joins the caller's transaction, locks rows in id
 * order (so overlapping multi-seat requests cannot deadlock each other) and re-checks the state
 * under the lock.
 */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class SeatInventory {
    public record PricedSeat(long id, int priceCents) {}

    private record LockedSeat(long id, String status, int priceCents) {}

    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;

    /** Locks the seats and checks they are all free. All or nothing. */
    public List<PricedSeat> lockAvailable(UUID eventId, List<Long> seatIds) {
        List<LockedSeat> seats = jdbc.sql("""
                SELECT s.id, s.status, tier_price(t.id, t.price_cents) AS price_cents FROM event_seats s JOIN price_tiers t ON t.id = s.tier_id
                WHERE s.event_id = :event AND s.id IN (:ids) ORDER BY s.id FOR UPDATE OF s""")
                .param("event", eventId).param("ids", seatIds).query(LockedSeat.class).list();
        if (seats.size() != seatIds.size()) {
            throw ApiException.badRequest("UNKNOWN_SEAT", "One or more seats do not belong to this event");
        }
        if (seats.stream().anyMatch(s -> !s.status().equals("AVAILABLE"))) {
            throw unavailable();
        }
        return seats.stream().map(s -> new PricedSeat(s.id(), s.priceCents())).toList();
    }

    /** Must follow {@link #lockAvailable} in the same transaction. */
    public void hold(UUID eventId, UUID reservationId, List<Long> seatIds) {
        int updated = jdbc.sql("""
                UPDATE event_seats SET status = 'HELD', reservation_id = :reservation
                WHERE event_id = :event AND id IN (:ids) AND status = 'AVAILABLE'""")
                .param("reservation", reservationId).param("event", eventId).param("ids", seatIds).update();
        if (updated != seatIds.size()) {
            throw unavailable();
        }
        events.publishEvent(new SeatsChanged(eventId, seatIds, SeatStatus.HELD));
    }

    /** Frees the seats a reservation still holds and returns their ids. */
    public List<Long> releaseHeld(UUID eventId, UUID reservationId) {
        List<Long> ids = jdbc.sql("""
                UPDATE event_seats SET status = 'AVAILABLE', reservation_id = NULL
                WHERE reservation_id = ? AND status = 'HELD' RETURNING id""")
                .param(reservationId).query(Long.class).list();
        if (!ids.isEmpty()) {
            events.publishEvent(new SeatsChanged(eventId, ids, SeatStatus.AVAILABLE));
        }
        return ids;
    }

    /** Converts held seats into sold seats. Returns how many were converted; the caller checks the count. */
    public int book(UUID eventId, UUID reservationId, UUID bookingId) {
        List<Long> ids = jdbc.sql("""
                UPDATE event_seats SET status = 'BOOKED', booking_id = :booking
                WHERE reservation_id = :reservation AND status = 'HELD' RETURNING id""")
                .param("booking", bookingId).param("reservation", reservationId).query(Long.class).list();
        events.publishEvent(new SeatsChanged(eventId, ids, SeatStatus.BOOKED));
        return ids.size();
    }

    public void releaseBooked(UUID eventId, UUID bookingId) {
        List<Long> ids = jdbc.sql("""
                UPDATE event_seats SET status = 'AVAILABLE', reservation_id = NULL, booking_id = NULL
                WHERE booking_id = ? AND status = 'BOOKED' RETURNING id""")
                .param(bookingId).query(Long.class).list();
        events.publishEvent(new SeatsChanged(eventId, ids, SeatStatus.AVAILABLE));
    }

    /** Admin: moves unsold seats to another price zone. Held and sold seats keep the price they were quoted. */
    public int rezone(UUID eventId, List<Long> seatIds, UUID tierId) {
        return jdbc.sql("UPDATE event_seats SET tier_id = :tier WHERE event_id = :event AND id IN (:ids) AND status IN ('AVAILABLE', 'BLOCKED')")
                .param("tier", tierId).param("event", eventId).param("ids", seatIds).update();
    }

    /** Admin: take seats off sale or put them back. Held and sold seats are left alone. */
    public int setBlocked(UUID eventId, List<Long> seatIds, boolean blocked) {
        List<Long> ids = jdbc.sql("""
                UPDATE event_seats SET status = :to
                WHERE event_id = :event AND id IN (:ids) AND status = :from RETURNING id""")
                .param("to", blocked ? "BLOCKED" : "AVAILABLE").param("from", blocked ? "AVAILABLE" : "BLOCKED")
                .param("event", eventId).param("ids", seatIds).query(Long.class).list();
        if (!ids.isEmpty()) {
            events.publishEvent(new SeatsChanged(eventId, ids, blocked ? SeatStatus.BLOCKED : SeatStatus.AVAILABLE));
        }
        return ids.size();
    }

    public static ApiException unavailable() {
        return ApiException.conflict("SEATS_UNAVAILABLE", "Someone just took one of those seats. Pick another and try again.");
    }
}
