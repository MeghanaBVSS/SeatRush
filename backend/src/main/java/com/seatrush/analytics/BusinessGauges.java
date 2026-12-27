package com.seatrush.analytics;

import com.seatrush.waitingroom.WaitingRoomService;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.function.ToDoubleFunction;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * State that lives in the database rather than in this process. Sampled on a timer, so a scrape never costs a query.
 * Every instance reports the same numbers: dashboards take the maximum, never the sum.
 */
@Slf4j
@Component
class BusinessGauges {
    record Sample(double outboxPending, double outboxOldestSeconds, double deadLetters, double activeHolds, double heldSeats,
                  double pendingPayments, double pendingRefunds, double failedRefunds) {}

    private final JdbcClient jdbc;
    private final WaitingRoomService waitingRoom;
    // NaN until measured: a gap in the graph is honest, a zero is not.
    private volatile Sample sample = new Sample(Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN);
    private volatile double waiting = Double.NaN;
    private volatile double inside = Double.NaN;

    BusinessGauges(JdbcClient jdbc, WaitingRoomService waitingRoom, MeterRegistry metrics) {
        this.jdbc = jdbc;
        this.waitingRoom = waitingRoom;
        gauge(metrics, "seatrush.outbox.pending", "Events committed but not published yet", Sample::outboxPending);
        gauge(metrics, "seatrush.outbox.oldest.seconds", "Age of the oldest unpublished event", Sample::outboxOldestSeconds);
        gauge(metrics, "seatrush.dead.letters", "Messages waiting for an operator", Sample::deadLetters);
        gauge(metrics, "seatrush.holds.active", "Reservations being paid for", Sample::activeHolds);
        gauge(metrics, "seatrush.seats.held", "Seats on hold", Sample::heldSeats);
        gauge(metrics, "seatrush.payments.pending", "Payments without an answer yet", Sample::pendingPayments);
        gauge(metrics, "seatrush.refunds.pending", "Refunds in progress", Sample::pendingRefunds);
        gauge(metrics, "seatrush.refunds.failed", "Refunds that need attention", Sample::failedRefunds);
        Gauge.builder("seatrush.queue.waiting", () -> waiting).description("People in waiting rooms").register(metrics);
        Gauge.builder("seatrush.queue.inside", () -> inside).description("People admitted and choosing seats").register(metrics);
    }

    private void gauge(MeterRegistry metrics, String name, String description, ToDoubleFunction<Sample> value) {
        Gauge.builder(name, () -> value.applyAsDouble(sample)).description(description).register(metrics);
    }

    @Scheduled(fixedDelay = 5_000, initialDelay = 5_000)
    void measure() {
        sample = jdbc.sql("""
                SELECT (SELECT count(*) FROM outbox_events WHERE published_at IS NULL) AS outbox_pending,
                       (SELECT coalesce(extract(epoch FROM now() - min(created_at)), 0) FROM outbox_events WHERE published_at IS NULL) AS outbox_oldest_seconds,
                       (SELECT count(*) FROM dead_letters WHERE resolution IS NULL) AS dead_letters,
                       (SELECT count(*) FROM reservations WHERE status = 'ACTIVE') AS active_holds,
                       (SELECT count(*) FROM event_seats WHERE status = 'HELD') AS held_seats,
                       (SELECT count(*) FROM payments WHERE status = 'PENDING') AS pending_payments,
                       (SELECT count(*) FROM refunds WHERE status = 'PENDING') AS pending_refunds,
                       (SELECT count(*) FROM refunds WHERE status = 'FAILED') AS failed_refunds""").query(Sample.class).single();
        try {
            var stats = waitingRoom.stats();
            waiting = stats.stream().mapToLong(WaitingRoomService.Stats::waiting).sum();
            inside = stats.stream().mapToLong(WaitingRoomService.Stats::active).sum();
        } catch (DataAccessException e) {
            waiting = Double.NaN;
            inside = Double.NaN;
            log.debug("Queue depth not measured: {}", e.toString());
        }
    }
}
