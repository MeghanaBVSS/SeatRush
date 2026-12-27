package com.seatrush.analytics;

import com.seatrush.waitingroom.WaitingRoomService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Read-only operational numbers, computed from PostgreSQL so they always match the books. */
@Service
@RequiredArgsConstructor
public class AnalyticsService {
    public record Totals(long revenueCents, long refundedCents, long confirmedBookings, long cancelledBookings, long seatsSold,
                         long seatsTotal, long activeHolds, long heldSeats, long paymentFailures24h, long bookingsLastHour,
                         long pendingRefunds, long failedRefunds, long outboxBacklog, long deadLetters) {}

    public record DayPoint(String day, long revenueCents, long bookings, long cancellations) {}

    public record MinutePoint(Instant minute, long bookings, long failures) {}

    public record Occupancy(UUID eventId, String title, long sold, long held, long total, long revenueCents) {}

    public record Overview(Instant at, Totals totals, List<DayPoint> daily, List<MinutePoint> live, List<Occupancy> occupancy,
                           List<WaitingRoomService.Stats> queues) {}

    public record AuditEntry(long id, Instant occurredAt, String actor, String action, String subject, JsonNode details) {}

    private record AuditRow(long id, Instant occurredAt, String actor, String action, String subject, String details) {}

    private final JdbcClient jdbc;
    private final WaitingRoomService waitingRoom;
    private final JsonMapper json;

    public Overview overview() {
        Totals totals = jdbc.sql("""
                SELECT (SELECT coalesce(sum(total_cents), 0) FROM bookings WHERE event_id NOT IN (SELECT id FROM events WHERE lab) AND status = 'CONFIRMED') AS revenue_cents,
                       (SELECT coalesce(sum(amount_cents), 0) FROM refunds WHERE status = 'COMPLETED') AS refunded_cents,
                       (SELECT count(*) FROM bookings WHERE event_id NOT IN (SELECT id FROM events WHERE lab) AND status = 'CONFIRMED') AS confirmed_bookings,
                       (SELECT count(*) FROM bookings WHERE event_id NOT IN (SELECT id FROM events WHERE lab) AND status <> 'CONFIRMED') AS cancelled_bookings,
                       (SELECT count(*) FROM event_seats WHERE event_id NOT IN (SELECT id FROM events WHERE lab) AND status = 'BOOKED') AS seats_sold,
                       (SELECT count(*) FROM event_seats WHERE event_id NOT IN (SELECT id FROM events WHERE lab) AND status <> 'BLOCKED') AS seats_total,
                       (SELECT count(*) FROM reservations WHERE event_id NOT IN (SELECT id FROM events WHERE lab) AND status = 'ACTIVE') AS active_holds,
                       (SELECT count(*) FROM event_seats WHERE event_id NOT IN (SELECT id FROM events WHERE lab) AND status = 'HELD') AS held_seats,
                       (SELECT count(*) FROM payments WHERE status = 'FAILED' AND updated_at > now() - interval '24 hours'
                           AND reservation_id NOT IN (SELECT r.id FROM reservations r JOIN events e ON e.id = r.event_id WHERE e.lab)) AS payment_failures24h,
                       (SELECT count(*) FROM bookings WHERE event_id NOT IN (SELECT id FROM events WHERE lab) AND created_at > now() - interval '1 hour') AS bookings_last_hour,
                       (SELECT count(*) FROM refunds WHERE status = 'PENDING') AS pending_refunds,
                       (SELECT count(*) FROM refunds WHERE status = 'FAILED') AS failed_refunds,
                       (SELECT count(*) FROM outbox_events WHERE published_at IS NULL) AS outbox_backlog,
                       (SELECT count(*) FROM dead_letters WHERE resolution IS NULL) AS dead_letters""").query(Totals.class).single();
        List<DayPoint> daily = jdbc.sql("""
                SELECT to_char(d, 'YYYY-MM-DD') AS day,
                       coalesce((SELECT sum(total_cents) FROM bookings b WHERE b.event_id NOT IN (SELECT id FROM events WHERE lab) AND b.created_at >= d AND b.created_at < d + interval '1 day' AND b.status = 'CONFIRMED'), 0) AS revenue_cents,
                       (SELECT count(*) FROM bookings b WHERE b.event_id NOT IN (SELECT id FROM events WHERE lab) AND b.created_at >= d AND b.created_at < d + interval '1 day') AS bookings,
                       (SELECT count(*) FROM bookings b WHERE b.cancelled_at >= d AND b.cancelled_at < d + interval '1 day') AS cancellations
                FROM generate_series(date_trunc('day', now()) - interval '13 days', date_trunc('day', now()), interval '1 day') d
                ORDER BY d""").query(DayPoint.class).list();
        List<MinutePoint> live = jdbc.sql("""
                SELECT m AS minute,
                       (SELECT count(*) FROM bookings b WHERE b.event_id NOT IN (SELECT id FROM events WHERE lab) AND b.created_at >= m AND b.created_at < m + interval '1 minute') AS bookings,
                       (SELECT count(*) FROM payments p WHERE p.status = 'FAILED' AND p.updated_at >= m AND p.updated_at < m + interval '1 minute'
                           AND p.reservation_id NOT IN (SELECT r.id FROM reservations r JOIN events e ON e.id = r.event_id WHERE e.lab)) AS failures
                FROM generate_series(date_trunc('minute', now()) - interval '29 minutes', date_trunc('minute', now()), interval '1 minute') m
                ORDER BY m""").query(MinutePoint.class).list();
        List<Occupancy> occupancy = jdbc.sql("""
                SELECT e.id AS event_id, e.title, s.sold, s.held, s.total,
                       coalesce((SELECT sum(total_cents) FROM bookings b WHERE b.event_id = e.id AND b.status = 'CONFIRMED'), 0) AS revenue_cents
                FROM events e CROSS JOIN LATERAL (
                    SELECT count(*) FILTER (WHERE status = 'BOOKED') AS sold, count(*) FILTER (WHERE status = 'HELD') AS held,
                           count(*) FILTER (WHERE status <> 'BLOCKED') AS total FROM event_seats x WHERE x.event_id = e.id) s
                WHERE e.status IN ('ON_SALE', 'PAUSED') AND NOT e.lab AND e.starts_at > now()
                ORDER BY s.sold::numeric / greatest(s.total, 1) DESC, e.title LIMIT 12""").query(Occupancy.class).list();
        return new Overview(Instant.now(), totals, daily, live, occupancy, waitingRoom.stats());
    }

    public List<AuditEntry> audit(Long beforeId, int limit) {
        return jdbc.sql("""
                SELECT id, occurred_at, actor, action, subject, details::text AS details FROM audit_log
                WHERE id < :before ORDER BY id DESC LIMIT :limit""")
                .param("before", beforeId == null ? Long.MAX_VALUE : beforeId).param("limit", limit)
                .query(AuditRow.class).list().stream()
                .map(r -> new AuditEntry(r.id(), r.occurredAt(), r.actor(), r.action(), r.subject(), json.readTree(r.details()))).toList();
    }
}
