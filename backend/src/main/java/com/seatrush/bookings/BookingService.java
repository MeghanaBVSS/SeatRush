package com.seatrush.bookings;

import com.seatrush.common.ApiException;
import com.seatrush.common.SeatRushProperties;
import com.seatrush.common.TxRunner;
import com.seatrush.events.Event;
import com.seatrush.events.EventService;
import com.seatrush.inventory.SeatInventory;
import com.seatrush.messaging.Outbox;
import com.seatrush.messaging.Topics;
import com.seatrush.reservations.Reservation;
import com.seatrush.reservations.ReservationService;
import com.seatrush.reservations.ReservationService.HeldSeat;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class BookingService {
    public record Summary(UUID id, String reference, String status, int totalCents, Instant createdAt, Instant cancelledAt,
                          UUID eventId, String eventSlug, String eventTitle, String imageKey, Instant startsAt, Instant doorsAt,
                          String venueName, String city, String timeZone, String venueAddress, int seatCount, String refundStatus) {}

    public record Occasion(String reference, String eventSlug, String eventTitle, String imageKey, Instant startsAt, Instant doorsAt,
                           String venueName, String city, String timeZone, String venueAddress) {}
    public record Received(Ticket ticket, Occasion event) {}

    /** {@code state} is VALID, USED, TRANSFERRED or CANCELLED. Only the holder of a VALID ticket gets its code. */
    public record Ticket(UUID id, String section, String row, int number, String tier, Integer priceCents, String state, String code,
                         String transferTo, Instant checkedInAt) {}

    public record Detail(Summary booking, boolean cancellable, Instant cancellableUntil, List<Ticket> tickets) {}

    private record TicketRow(UUID id, String section, String row, int number, String tier, int priceCents, boolean active, int codeVersion,
                             UUID holder, Instant checkedInAt, String offeredTo, String holderEmail) {}

    /** No 0/O or 1/I, because people read references aloud. */
    private static final String ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String SUMMARY = """
            SELECT b.id, b.reference, b.status, b.total_cents, b.created_at, b.cancelled_at, e.id AS event_id, e.slug AS event_slug,
                   e.title AS event_title, e.image_key, e.starts_at, e.doors_at, v.name AS venue_name, v.city, v.time_zone, v.address AS venue_address,
                   (SELECT count(*) FROM booking_seats s WHERE s.booking_id = b.id) AS seat_count,
                   (SELECT r.status FROM refunds r WHERE r.booking_id = b.id) AS refund_status
            FROM bookings b JOIN events e ON e.id = b.event_id JOIN venues v ON v.id = e.venue_id
            """;

    private final BookingRepository bookings;
    private final ReservationService reservations;
    private final EventService events;
    private final SeatInventory inventory;
    private final RefundPort refunds;
    private final Outbox outbox;
    private final JdbcClient jdbc;
    private final TxRunner tx;
    private final TicketCodes codes;
    private final SeatRushProperties props;

    /**
     * Turns a locked, still active reservation into a booking. Runs inside the payment settlement transaction, so
     * the payment, booking, seats and outbox event commit together or not at all.
     */
    public Booking confirm(Reservation r) {
        List<HeldSeat> seats = reservations.seats(r.getId());
        Booking booking = bookings.saveAndFlush(new Booking(UUID.randomUUID(), newReference(), r.getId(), r.getUserId(),
                r.getEventId(), Booking.Status.CONFIRMED, r.getTotalCents(), Instant.now(), null));
        // The partial unique index on booking_seats rejects this insert if any seat is already sold.
        seats.forEach(s -> jdbc.sql("INSERT INTO booking_seats (id, booking_id, event_seat_id, price_cents) VALUES (?, ?, ?, ?)")
                .params(UUID.randomUUID(), booking.getId(), s.id(), s.priceCents()).update());
        int booked = inventory.book(r.getEventId(), r.getId(), booking.getId());
        if (booked != seats.size()) {
            throw new IllegalStateException("Reservation " + r.getId() + " owns " + booked + " of " + seats.size() + " seats");
        }
        reservations.confirm(r);
        Event e = events.require(r.getEventId());
        outbox.append(Topics.BOOKINGS, booking.getId().toString(), "BookingConfirmed", Map.of(
                "bookingId", booking.getId(), "reference", booking.getReference(), "userId", r.getUserId(),
                "eventId", e.getId(), "eventTitle", e.getTitle(), "seats", seats.size(), "totalCents", r.getTotalCents()));
        return booking;
    }

    public Detail cancel(UUID userId, UUID bookingId) {
        tx.run(() -> {
            Booking b = bookings.lock(bookingId).filter(x -> x.getUserId().equals(userId))
                    .orElseThrow(() -> ApiException.notFound("Booking"));
            if (b.getStatus() != Booking.Status.CONFIRMED) {
                return; // already cancelled: repeating the request changes nothing
            }
            if (!Instant.now().isBefore(cutoff(events.require(b.getEventId()).getStartsAt()))) {
                throw ApiException.conflict("TOO_LATE_TO_CANCEL", "Bookings can be cancelled until "
                        + props.bookings().cancellationCutoff().toHours() + " hours before the event");
            }
            // Locks the tickets, so a transfer or a scan cannot happen between this check and the cancellation.
            boolean bound = jdbc.sql("SELECT holder_id IS NOT NULL OR checked_in_at IS NOT NULL FROM booking_seats WHERE booking_id = ? ORDER BY id FOR UPDATE")
                    .param(bookingId).query(Boolean.class).list().contains(true);
            if (bound) {
                throw ApiException.conflict("TICKETS_IN_USE", "A ticket from this booking was transferred or already used, so it cannot be cancelled");
            }
            cancelLocked(b, "Cancelled by customer");
        });
        return detail(userId, bookingId);
    }

    /** Admin cancelled the event: each booking is its own short transaction, so a crash can simply be resumed. */
    public int cancelAllForEvent(UUID eventId) {
        int cancelled = 0;
        for (UUID id : bookings.confirmedIds(eventId)) {
            cancelled += tx.call(() -> {
                Booking b = bookings.lock(id).orElseThrow();
                if (b.getStatus() != Booking.Status.CONFIRMED) {
                    return 0;
                }
                cancelLocked(b, "Event cancelled by organiser");
                return 1;
            });
        }
        return cancelled;
    }

    private void cancelLocked(Booking b, String reason) {
        b.cancel();
        bookings.saveAndFlush(b);
        refunds.requestRefund(b.getReservationId(), b.getId(), reason);
        jdbc.sql("UPDATE booking_seats SET active = false WHERE booking_id = ?").param(b.getId()).update();
        inventory.releaseBooked(b.getEventId(), b.getId());
        Event e = events.require(b.getEventId());
        outbox.append(Topics.BOOKINGS, b.getId().toString(), "BookingCancelled", Map.of(
                "bookingId", b.getId(), "reference", b.getReference(), "userId", b.getUserId(), "eventId", b.getEventId(),
                "eventTitle", e.getTitle(), "totalCents", b.getTotalCents(), "reason", reason));
    }

    /** Called by payments when the provider confirmed the refund. */
    public void markRefunded(UUID bookingId) {
        Booking b = bookings.lock(bookingId).orElseThrow();
        b.refunded();
        bookings.saveAndFlush(b);
    }

    public List<Summary> list(UUID userId) {
        return jdbc.sql(SUMMARY + " WHERE b.user_id = ? ORDER BY b.created_at DESC LIMIT 200").param(userId).query(Summary.class).list();
    }

    public Detail detail(UUID userId, UUID bookingId) {
        Summary s = jdbc.sql(SUMMARY + " WHERE b.id = ? AND b.user_id = ?").params(bookingId, userId)
                .query(Summary.class).optional().orElseThrow(() -> ApiException.notFound("Booking"));
        List<Ticket> tickets = tickets("bs.booking_id = ?", bookingId, userId);
        Instant until = cutoff(s.startsAt());
        boolean untouched = tickets.stream().allMatch(t -> t.state().equals("VALID"));
        return new Detail(s, s.status().equals("CONFIRMED") && untouched && Instant.now().isBefore(until), until, tickets);
    }

    /** Tickets that somebody else bought and passed on to this customer. */
    public List<Received> received(UUID userId) {
        return jdbc.sql("""
                SELECT bs.id FROM booking_seats bs JOIN bookings b ON b.id = bs.booking_id JOIN events e ON e.id = b.event_id
                WHERE bs.holder_id = ? ORDER BY e.starts_at DESC, bs.id LIMIT 200""").param(userId).query(UUID.class).list().stream()
                .map(id -> held(userId, id)).toList();
    }

    /** One ticket with its event, for the person who holds it. What the buyer paid stays with the buyer. */
    public Received held(UUID userId, UUID ticketId) {
        Occasion occasion = jdbc.sql("""
                SELECT b.reference, e.slug AS event_slug, e.title AS event_title, e.image_key, e.starts_at, e.doors_at,
                       v.name AS venue_name, v.city, v.time_zone, v.address AS venue_address
                FROM booking_seats bs JOIN bookings b ON b.id = bs.booking_id JOIN events e ON e.id = b.event_id JOIN venues v ON v.id = e.venue_id
                WHERE bs.id = ? AND coalesce(bs.holder_id, b.user_id) = ?""").params(ticketId, userId).query(Occasion.class).optional()
                .orElseThrow(() -> ApiException.notFound("Ticket"));
        Ticket t = tickets("bs.id = ?", ticketId, userId).getFirst();
        return new Received(new Ticket(t.id(), t.section(), t.row(), t.number(), t.tier(), null, t.state(), t.code(), t.transferTo(), t.checkedInAt()), occasion);
    }

    /** {@code condition} is a constant of this class, never input. */
    private List<Ticket> tickets(String condition, UUID id, UUID viewer) {
        return jdbc.sql("""
                SELECT bs.id, sec.name AS section, vs.row_label AS row, vs.seat_number AS number, t.name AS tier, bs.price_cents, bs.active,
                       bs.code_version, coalesce(bs.holder_id, b.user_id) AS holder, bs.checked_in_at,
                       (SELECT to_email FROM ticket_transfers x WHERE x.booking_seat_id = bs.id AND x.status = 'PENDING' AND x.expires_at > now()) AS offered_to,
                       (SELECT email FROM users u WHERE u.id = bs.holder_id) AS holder_email
                FROM booking_seats bs
                JOIN bookings b ON b.id = bs.booking_id
                JOIN event_seats es ON es.id = bs.event_seat_id
                JOIN price_tiers t ON t.id = es.tier_id
                JOIN venue_seats vs ON vs.id = es.venue_seat_id
                JOIN venue_sections sec ON sec.id = vs.section_id
                WHERE """ + " " + condition + " ORDER BY es.id").param(id).query(TicketRow.class).list().stream()
                .map(t -> {
                    String state = !t.active() ? "CANCELLED" : !t.holder().equals(viewer) ? "TRANSFERRED" : t.checkedInAt() != null ? "USED" : "VALID";
                    return new Ticket(t.id(), t.section(), t.row(), t.number(), t.tier(), t.priceCents(), state,
                            state.equals("VALID") ? codes.code(t.id(), t.codeVersion()) : null,
                            state.equals("TRANSFERRED") ? t.holderEmail() : t.offeredTo(), t.checkedInAt());
                }).toList();
    }

    private Instant cutoff(Instant startsAt) {
        return startsAt.minus(props.bookings().cancellationCutoff());
    }

    public static String newReference() {
        StringBuilder s = new StringBuilder("SR-");
        for (int i = 0; i < 8; i++) {
            s.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return s.toString();
    }
}
