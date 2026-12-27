package com.seatrush.tickets;

import com.seatrush.bookings.TicketCodes;
import com.seatrush.bookings.TicketCodes.Parsed;
import com.seatrush.common.ApiException;
import com.seatrush.common.SeatRushProperties;
import com.seatrush.common.TxRunner;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Admission at the door. One conditional update decides, so two scanners can never admit the same ticket twice. */
@Service
@RequiredArgsConstructor
public class GateService {
    public enum Result { ADMITTED, ALREADY_USED, REPLACED, CANCELLED, WRONG_EVENT, NOT_OPEN, INVALID }

    public record GateEvent(UUID id, String title, String imageKey, Instant startsAt, Instant doorsAt, String timeZone, String venueName,
                            long sold, long admitted, Instant opensAt) {}
    public record Scan(Result result, String section, String row, Integer number, String tier, Instant checkedInAt, long sold, long admitted) {}
    public record LogEntry(String result, String seat, String staff, Instant scannedAt) {}
    /** What anybody who scans a ticket may see. No names and no order details. */
    public record PublicCheck(String state, String eventTitle, String eventSlug, String imageKey, Instant startsAt, Instant doorsAt,
                              String timeZone, String venueName, String venueAddress, String section, String row, Integer number, String tier) {}

    private record Row(UUID id, UUID eventId, boolean active, int codeVersion, Instant checkedInAt, UUID checkInKey, String section, String row,
                       int number, String tier, String eventTitle, String eventSlug, String imageKey, Instant startsAt, Instant doorsAt,
                       String timeZone, String venueName, String venueAddress) {}
    private record Counts(long sold, long admitted) {}

    private static final String EVENTS = """
            SELECT e.id, e.title, e.image_key, e.starts_at, e.doors_at, v.time_zone, v.name AS venue_name,
                   (SELECT count(*) FROM booking_seats bs JOIN event_seats es ON es.id = bs.event_seat_id WHERE es.event_id = e.id AND bs.active) AS sold,
                   (SELECT count(*) FROM booking_seats bs JOIN event_seats es ON es.id = bs.event_seat_id WHERE es.event_id = e.id AND bs.active AND bs.checked_in_at IS NOT NULL) AS admitted,
                   e.doors_at - make_interval(secs => :before) AS opens_at
            FROM events e JOIN venues v ON v.id = e.venue_id
            WHERE e.status IN ('ON_SALE', 'PAUSED') AND NOT e.lab AND e.starts_at > now() - interval '12 hours'
              AND (:admin OR EXISTS (SELECT 1 FROM venue_staff s WHERE s.venue_id = e.venue_id AND s.user_id = :staff))
            """;

    private final JdbcClient jdbc;
    private final TxRunner tx;
    private final TicketCodes codes;
    private final SeatRushProperties props;
    private final MeterRegistry metrics;

    public List<GateEvent> events(UUID staff, boolean admin) {
        return jdbc.sql(EVENTS + " ORDER BY e.starts_at LIMIT 300").param("before", props.bookings().gateOpensBefore().toSeconds())
                .param("admin", admin).param("staff", staff).query(GateEvent.class).list();
    }

    private GateEvent event(UUID staff, boolean admin, UUID eventId) {
        return jdbc.sql(EVENTS + " AND e.id = :id").param("before", props.bookings().gateOpensBefore().toSeconds())
                .param("admin", admin).param("staff", staff).param("id", eventId).query(GateEvent.class).optional()
                .orElseThrow(() -> ApiException.notFound("Event at your venue"));
    }

    /** {@code key} identifies one scan attempt. Repeating it after a lost answer admits the same guest, not a second one. */
    public Scan scan(UUID staff, boolean admin, UUID eventId, String scanned, UUID key) {
        GateEvent event = event(staff, admin, eventId);
        Scan scan = tx.call(() -> decide(staff, event, scanned, key));
        metrics.counter("seatrush.gate.scans", "result", scan.result().name()).increment();
        return scan;
    }

    private Scan decide(UUID staff, GateEvent event, String scanned, UUID key) {
        Optional<Parsed> code = codes.parse(scanned);
        Row t = code.flatMap(c -> find(c.ticketId(), true)).orElse(null);
        Result result;
        if (t == null) {
            result = Result.INVALID;
        } else if (!codes.matches(code.get(), t.codeVersion())) {
            result = codes.replaced(code.get(), t.codeVersion()) ? Result.REPLACED : Result.INVALID;
        } else if (!t.eventId().equals(event.id())) {
            result = Result.WRONG_EVENT;
        } else if (!t.active()) {
            result = Result.CANCELLED;
        } else if (t.checkedInAt() != null) {
            result = key.equals(t.checkInKey()) ? Result.ADMITTED : Result.ALREADY_USED;
        } else if (Instant.now().isBefore(event.opensAt())) {
            result = Result.NOT_OPEN;
        } else {
            result = Result.ADMITTED;
        }
        boolean known = t != null && result != Result.INVALID;
        Instant at = known ? t.checkedInAt() : null;
        if (result == Result.ADMITTED && at == null) {
            at = Instant.now();
            int updated = jdbc.sql("""
                    UPDATE booking_seats SET checked_in_at = now(), checked_in_by = ?, check_in_key = ?
                    WHERE id = ? AND active AND checked_in_at IS NULL""").params(staff, key, t.id()).update();
            if (updated != 1) {
                throw new IllegalStateException("Ticket " + t.id() + " changed while it was locked");
            }
        }
        jdbc.sql("INSERT INTO ticket_scans (event_id, booking_seat_id, staff_id, result) VALUES (?, ?, ?, ?)")
                .params(event.id(), known ? t.id() : null, staff, result.name()).update();
        Counts c = counts(event.id());
        return known ? new Scan(result, t.section(), t.row(), t.number(), t.tier(), at, c.sold(), c.admitted())
                : new Scan(result, null, null, null, null, null, c.sold(), c.admitted());
    }

    public List<LogEntry> log(UUID staff, boolean admin, UUID eventId) {
        event(staff, admin, eventId);
        return jdbc.sql("""
                SELECT x.result, s.name || ', row ' || vs.row_label || ', seat ' || vs.seat_number AS seat, u.full_name AS staff, x.scanned_at
                FROM ticket_scans x JOIN users u ON u.id = x.staff_id
                LEFT JOIN booking_seats bs ON bs.id = x.booking_seat_id LEFT JOIN event_seats es ON es.id = bs.event_seat_id
                LEFT JOIN venue_seats vs ON vs.id = es.venue_seat_id LEFT JOIN venue_sections s ON s.id = vs.section_id
                WHERE x.event_id = ? ORDER BY x.id DESC LIMIT 25""").param(eventId).query(LogEntry.class).list();
    }

    /** Read-only answer for the page behind the QR. Never checks anybody in. */
    public PublicCheck check(String scanned) {
        Optional<Parsed> code = codes.parse(scanned);
        Row t = code.flatMap(c -> find(c.ticketId(), false)).orElse(null);
        if (t == null || !(codes.matches(code.get(), t.codeVersion()) || codes.replaced(code.get(), t.codeVersion()))) {
            return new PublicCheck("INVALID", null, null, null, null, null, null, null, null, null, null, null, null);
        }
        String state = !codes.matches(code.get(), t.codeVersion()) ? "REPLACED" : !t.active() ? "CANCELLED" : t.checkedInAt() != null ? "USED" : "VALID";
        return new PublicCheck(state, t.eventTitle(), t.eventSlug(), t.imageKey(), t.startsAt(), t.doorsAt(), t.timeZone(), t.venueName(),
                t.venueAddress(), t.section(), t.row(), t.number(), t.tier());
    }

    private Optional<Row> find(UUID ticketId, boolean lock) {
        return jdbc.sql("""
                SELECT bs.id, es.event_id, bs.active, bs.code_version, bs.checked_in_at, bs.check_in_key, s.name AS section, vs.row_label AS row,
                       vs.seat_number AS number, p.name AS tier, e.title AS event_title, e.slug AS event_slug, e.image_key, e.starts_at, e.doors_at,
                       v.time_zone, v.name AS venue_name, v.address AS venue_address
                FROM booking_seats bs JOIN event_seats es ON es.id = bs.event_seat_id JOIN price_tiers p ON p.id = es.tier_id
                JOIN venue_seats vs ON vs.id = es.venue_seat_id JOIN venue_sections s ON s.id = vs.section_id
                JOIN events e ON e.id = es.event_id JOIN venues v ON v.id = e.venue_id
                WHERE bs.id = ?""" + (lock ? " FOR UPDATE OF bs" : "")).param(ticketId).query(Row.class).optional();
    }

    private Counts counts(UUID eventId) {
        return jdbc.sql("""
                SELECT count(*) AS sold, count(*) FILTER (WHERE bs.checked_in_at IS NOT NULL) AS admitted
                FROM booking_seats bs JOIN event_seats es ON es.id = bs.event_seat_id WHERE es.event_id = ? AND bs.active""")
                .param(eventId).query(Counts.class).single();
    }
}
