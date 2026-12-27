package com.seatrush.tickets;

import com.seatrush.common.ApiException;
import com.seatrush.common.RateLimiter;
import com.seatrush.common.SeatRushProperties;
import com.seatrush.common.TxRunner;
import com.seatrush.messaging.Outbox;
import com.seatrush.messaging.Topics;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Hands a ticket to somebody else. The recipient needs both the secret link and an account with the named address.
 * Only a hash of the link is stored, so reading the database does not let anybody claim a ticket.
 */
@Service
@RequiredArgsConstructor
public class TransferService {
    private static final SecureRandom RANDOM = new SecureRandom();

    /** The token is shown once, to the sender. */
    public record Offer(String token, String toEmail, Instant expiresAt) {}
    public record Preview(String eventTitle, String eventSlug, String imageKey, Instant startsAt, String timeZone, String venueName,
                          String city, String section, String row, int number, String fromName, String toEmail, Instant expiresAt) {}
    public record Accepted(UUID ticketId) {}

    private record Locked(UUID id, UUID bookingId, UUID holder, boolean active, Instant checkedInAt, Instant startsAt, String title) {}
    private record Open(UUID id, UUID bookingSeatId, UUID fromUserId, String toEmail, Instant expiresAt) {}

    private final JdbcClient jdbc;
    private final TxRunner tx;
    private final Outbox outbox;
    private final RateLimiter limiter;
    private final SeatRushProperties props;

    public Offer offer(UUID userId, UUID ticketId, String email) {
        if (limiter.increment("transfer:" + userId, Duration.ofHours(1)) > 30) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many transfers. Try again in an hour.");
        }
        String to = email.strip().toLowerCase(Locale.ROOT);
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant now = Instant.now();
        Instant latest = now.plus(props.bookings().transferTtl());
        return tx.call(() -> {
            Locked t = lock(ticketId);
            if (!t.holder().equals(userId)) {
                throw ApiException.notFound("Ticket");
            }
            requireUsable(t);
            if (to.equals(emailOf(userId))) {
                throw ApiException.badRequest("OWN_ADDRESS", "This ticket is already yours. Enter somebody else's address.");
            }
            close(ticketId); // a new offer replaces the previous link
            Instant expires = latest.isBefore(t.startsAt()) ? latest : t.startsAt();
            jdbc.sql("""
                    INSERT INTO ticket_transfers (id, booking_seat_id, from_user_id, to_email, token_hash, status, created_at, expires_at)
                    VALUES (?, ?, ?, ?, ?, 'PENDING', ?, ?)""")
                    .params(UUID.randomUUID(), ticketId, userId, to, hash(token), now.atOffset(ZoneOffset.UTC), expires.atOffset(ZoneOffset.UTC)).update();
            return new Offer(token, to, expires);
        });
    }

    public void withdraw(UUID userId, UUID ticketId) {
        tx.run(() -> {
            if (!lock(ticketId).holder().equals(userId)) {
                throw ApiException.notFound("Ticket");
            }
            close(ticketId);
        });
    }

    public Preview preview(UUID userId, String token) {
        Open o = open(token, false);
        requireRecipient(userId, o);
        return jdbc.sql("""
                SELECT e.title AS event_title, e.slug AS event_slug, e.image_key, e.starts_at, v.time_zone, v.name AS venue_name, v.city,
                       s.name AS section, vs.row_label AS row, vs.seat_number AS number, u.full_name AS from_name, x.to_email, x.expires_at
                FROM ticket_transfers x JOIN users u ON u.id = x.from_user_id
                JOIN booking_seats bs ON bs.id = x.booking_seat_id JOIN event_seats es ON es.id = bs.event_seat_id
                JOIN events e ON e.id = es.event_id JOIN venues v ON v.id = e.venue_id
                JOIN venue_seats vs ON vs.id = es.venue_seat_id JOIN venue_sections s ON s.id = vs.section_id
                WHERE x.id = ?""").param(o.id()).query(Preview.class).single();
    }

    public Accepted accept(UUID userId, String token) {
        UUID ticketId = open(token, false).bookingSeatId();
        return tx.call(() -> {
            // Same order everywhere: the ticket first, then its transfer. The offer is read again under the lock.
            Locked t = lock(ticketId);
            Open o = open(token, true);
            requireRecipient(userId, o);
            requireUsable(t);
            if (!t.holder().equals(o.fromUserId())) {
                throw gone();
            }
            jdbc.sql("UPDATE booking_seats SET holder_id = ?, code_version = code_version + 1 WHERE id = ?").params(userId, ticketId).update();
            jdbc.sql("UPDATE ticket_transfers SET status = 'ACCEPTED', closed_at = now() WHERE id = ?").param(o.id()).update();
            outbox.append(Topics.BOOKINGS, t.bookingId().toString(), "TicketTransferred", Map.of("ticketId", ticketId,
                    "bookingId", t.bookingId(), "userId", o.fromUserId(), "toUserId", userId, "toEmail", o.toEmail(), "eventTitle", t.title()));
            return new Accepted(ticketId);
        });
    }

    private Locked lock(UUID ticketId) {
        return jdbc.sql("""
                SELECT bs.id, bs.booking_id, coalesce(bs.holder_id, b.user_id) AS holder, bs.active, bs.checked_in_at, e.starts_at, e.title
                FROM booking_seats bs JOIN bookings b ON b.id = bs.booking_id JOIN events e ON e.id = b.event_id
                WHERE bs.id = ? FOR UPDATE OF bs""").param(ticketId).query(Locked.class).optional().orElseThrow(() -> ApiException.notFound("Ticket"));
    }

    private Open open(String token, boolean lock) {
        return jdbc.sql("SELECT id, booking_seat_id, from_user_id, to_email, expires_at FROM ticket_transfers"
                        + " WHERE token_hash = ? AND status = 'PENDING' AND expires_at > now()" + (lock ? " FOR UPDATE" : ""))
                .param(hash(token)).query(Open.class).optional().orElseThrow(TransferService::gone);
    }

    private void requireRecipient(UUID userId, Open o) {
        if (!o.toEmail().equals(emailOf(userId))) {
            throw new ApiException(HttpStatus.FORBIDDEN, "WRONG_ACCOUNT", "This ticket was sent to a different address. Sign in with the account it was sent to.");
        }
    }

    private static void requireUsable(Locked t) {
        if (!t.active() || t.checkedInAt() != null || !t.startsAt().isAfter(Instant.now())) {
            throw ApiException.conflict("TICKET_CLOSED", "This ticket was cancelled or used, or the event has started");
        }
    }

    private void close(UUID ticketId) {
        jdbc.sql("UPDATE ticket_transfers SET status = 'CANCELLED', closed_at = now() WHERE booking_seat_id = ? AND status = 'PENDING'").param(ticketId).update();
    }

    private String emailOf(UUID userId) {
        return jdbc.sql("SELECT email FROM users WHERE id = ?").param(userId).query(String.class).single();
    }

    private static ApiException gone() {
        return new ApiException(HttpStatus.GONE, "TRANSFER_CLOSED", "This link was already used, withdrawn or has expired");
    }

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
