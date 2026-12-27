package com.seatrush.reservations;

import com.seatrush.common.ApiException;
import com.seatrush.common.SeatRushProperties;
import com.seatrush.common.TxRunner;
import com.seatrush.events.Event;
import com.seatrush.events.EventService;
import com.seatrush.inventory.SeatHoldCache;
import com.seatrush.inventory.SeatInventory;
import com.seatrush.inventory.SeatInventory.PricedSeat;
import com.seatrush.messaging.Outbox;
import com.seatrush.messaging.Topics;
import com.seatrush.waitingroom.WaitingRoomService;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Slf4j
@Service
@RequiredArgsConstructor
public class ReservationService {
    public record HeldSeat(long id, String section, String row, int number, String tier, int priceCents) {}

    /** {@code remainingMs} is computed on the server, so a wrong client clock cannot distort the countdown. */
    public record View(UUID id, UUID eventId, String eventSlug, String eventTitle, String status, Instant expiresAt,
                       long remainingMs, int totalCents, List<HeldSeat> seats) {}

    private static final int EXPIRY_BATCH = 100;

    private final ReservationRepository reservations;
    private final EventService events;
    private final SeatInventory inventory;
    private final SeatHoldCache holds;
    private final WaitingRoomService waitingRoom;
    private final Outbox outbox;
    private final JdbcClient jdbc;
    private final TxRunner tx;
    private final SeatRushProperties props;

    /**
     * Holds every requested seat or none. Redis rejects most losers cheaply; PostgreSQL row locks make the
     * actual decision.
     */
    public View create(UUID userId, UUID eventId, List<Long> requested, String idempotencyKey, String admissionToken,
                       Integer expectedTotalCents) {
        List<Long> seatIds = requested.stream().distinct().sorted().toList();
        Optional<Reservation> replay = reservations.findByUserIdAndIdempotencyKey(userId, idempotencyKey);
        if (replay.isPresent()) {
            return replayed(replay.get(), eventId, seatIds);
        }
        Event event = events.requireOnSale(eventId);
        if (seatIds.size() != requested.size() || seatIds.size() > event.getMaxSeatsPerOrder()) {
            throw ApiException.badRequest("SEAT_LIMIT", "Choose between 1 and " + event.getMaxSeatsPerOrder() + " different seats");
        }
        waitingRoom.requireAdmission(event, userId, admissionToken);

        UUID id = UUID.randomUUID();
        Duration ttl = props.reservations().hold();
        if (!holds.claim(eventId, seatIds, id, ttl)) {
            throw SeatInventory.unavailable();
        }
        try {
            return tx.call(() -> {
                List<PricedSeat> seats = inventory.lockAvailable(eventId, seatIds);
                int total = seats.stream().mapToInt(PricedSeat::priceCents).sum();
                if (expectedTotalCents != null && expectedTotalCents != total) {
                    // A flash sale began or ended while the customer was choosing. Never charge a price they have not seen.
                    throw ApiException.conflict("PRICE_CHANGED", "The price just changed. Check the new total and try again.");
                }
                Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
                Reservation r = reservations.saveAndFlush(new Reservation(id, eventId, userId, Reservation.Status.ACTIVE,
                        total, idempotencyKey, now, now.plus(ttl), null));
                seats.forEach(s -> jdbc.sql("INSERT INTO reservation_seats (reservation_id, event_seat_id, price_cents) VALUES (?, ?, ?)")
                        .params(id, s.id(), s.priceCents()).update());
                inventory.hold(eventId, id, seatIds);
                return view(r);
            });
        } catch (DataIntegrityViolationException e) {
            holds.release(eventId, seatIds, id);
            // Either a concurrent request with the same key won, or the customer already holds seats for this event.
            Optional<Reservation> winner = reservations.findByUserIdAndIdempotencyKey(userId, idempotencyKey);
            if (winner.isPresent()) {
                return replayed(winner.get(), eventId, seatIds);
            }
            if (reservations.findByUserIdAndEventIdAndStatus(userId, eventId, Reservation.Status.ACTIVE).isPresent()) {
                throw ApiException.conflict("ACTIVE_RESERVATION", "You already hold seats for this event. Finish or release them first.");
            }
            throw e;
        } catch (RuntimeException e) {
            holds.release(eventId, seatIds, id);
            throw e;
        }
    }

    public View get(UUID userId, UUID reservationId) {
        return view(owned(userId, reservations.findById(reservationId)));
    }

    public Optional<View> activeFor(UUID userId, UUID eventId) {
        return reservations.findByUserIdAndEventIdAndStatus(userId, eventId, Reservation.Status.ACTIVE)
                .filter(r -> r.getExpiresAt().isAfter(Instant.now())).map(this::view);
    }

    public void cancel(UUID userId, UUID reservationId) {
        tx.run(() -> {
            Reservation r = owned(userId, reservations.lock(reservationId));
            if (r.getStatus() == Reservation.Status.CANCELLED) {
                return; // repeated request
            }
            if (!r.isActive()) {
                throw ApiException.conflict("RESERVATION_CLOSED", "This reservation can no longer be released");
            }
            release(r, Reservation.Status.CANCELLED);
        });
    }

    @Scheduled(fixedDelay = 1_000)
    void expireScheduled() {
        while (expireDue() == EXPIRY_BATCH) {
            log.debug("More expired reservations pending");
        }
    }

    /** SKIP LOCKED lets several instances share the work and never waits for a payment that is settling. */
    public int expireDue() {
        List<UUID> due = jdbc.sql("""
                SELECT id FROM reservations WHERE status = 'ACTIVE' AND expires_at <= now()
                ORDER BY expires_at LIMIT ?""").param(EXPIRY_BATCH).query(UUID.class).list();
        int expired = 0;
        for (UUID id : due) {
            expired += tx.call(() -> {
                boolean locked = jdbc.sql("""
                        SELECT id FROM reservations WHERE id = ? AND status = 'ACTIVE' AND expires_at <= now()
                        FOR UPDATE SKIP LOCKED""").param(id).query(UUID.class).optional().isPresent();
                if (!locked) {
                    return 0;
                }
                Reservation r = reservations.lock(id).orElseThrow();
                release(r, Reservation.Status.EXPIRED);
                outbox.append(Topics.RESERVATIONS, id.toString(), "ReservationExpired", Map.of(
                        "reservationId", id, "userId", r.getUserId(), "eventId", r.getEventId(),
                        "eventTitle", events.require(r.getEventId()).getTitle()));
                return 1;
            });
        }
        return expired;
    }

    private void release(Reservation r, Reservation.Status outcome) {
        r.close(outcome);
        reservations.saveAndFlush(r);
        List<Long> freed = inventory.releaseHeld(r.getEventId(), r.getId());
        afterCommit(() -> holds.release(r.getEventId(), freed, r.getId()));
    }

    /** First lock in the global order reservation, payment, booking, seats. */
    public Reservation lockForSettlement(UUID reservationId) {
        return reservations.lock(reservationId).orElseThrow(() -> ApiException.notFound("Reservation"));
    }

    /** Locks a reservation that must still be payable by this customer. */
    public Reservation lockPayable(UUID userId, UUID reservationId) {
        Reservation r = owned(userId, reservations.lock(reservationId));
        if (!r.isActive() || !r.getExpiresAt().isAfter(Instant.now())) {
            throw new ApiException(HttpStatus.GONE, "RESERVATION_EXPIRED", "Your hold has ended and the seats were released");
        }
        return r;
    }

    /** Called inside the settlement transaction once the seats have been sold. */
    public void confirm(Reservation r) {
        r.close(Reservation.Status.CONFIRMED);
        reservations.saveAndFlush(r);
        List<Long> seatIds = seats(r.getId()).stream().map(HeldSeat::id).toList();
        afterCommit(() -> {
            holds.release(r.getEventId(), seatIds, r.getId());
            waitingRoom.release(r.getEventId(), r.getUserId());
        });
    }

    public List<HeldSeat> seats(UUID reservationId) {
        return jdbc.sql("""
                SELECT es.id, vsec.name AS section, vs.row_label AS row, vs.seat_number AS number, t.name AS tier, rs.price_cents
                FROM reservation_seats rs
                JOIN event_seats es ON es.id = rs.event_seat_id
                JOIN price_tiers t ON t.id = es.tier_id
                JOIN venue_seats vs ON vs.id = es.venue_seat_id
                JOIN venue_sections vsec ON vsec.id = vs.section_id
                WHERE rs.reservation_id = ? ORDER BY es.id""").param(reservationId).query(HeldSeat.class).list();
    }

    private View replayed(Reservation r, UUID eventId, List<Long> seatIds) {
        View view = view(r);
        if (!r.getEventId().equals(eventId) || !view.seats().stream().map(HeldSeat::id).toList().equals(seatIds)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "IDEMPOTENCY_MISMATCH",
                    "This idempotency key was already used for a different request");
        }
        return view;
    }

    private View view(Reservation r) {
        Event e = events.require(r.getEventId());
        long remaining = r.isActive() ? Math.max(0, Duration.between(Instant.now(), r.getExpiresAt()).toMillis()) : 0;
        return new View(r.getId(), e.getId(), e.getSlug(), e.getTitle(), r.getStatus().name(), r.getExpiresAt(), remaining,
                r.getTotalCents(), seats(r.getId()));
    }

    /** Someone else's reservation looks exactly like a missing one. */
    private static Reservation owned(UUID userId, Optional<Reservation> r) {
        return r.filter(x -> x.getUserId().equals(userId)).orElseThrow(() -> ApiException.notFound("Reservation"));
    }

    private static void afterCommit(Runnable action) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }
}
