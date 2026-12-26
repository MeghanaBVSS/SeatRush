package com.seatrush.messaging;

import com.seatrush.common.TxRunner;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Publishes committed outbox rows. A batch is leased in one short transaction, sent without holding
 * any lock, then acknowledged. A crash after sending leads to a second send, never to a lost event,
 * which is why consumers deduplicate.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OutboxRelay {
    private static final int BATCH = 200;
    private static final int LEASE_SECONDS = 30;

    record Row(UUID id, String topic, String messageKey, String payload) {}

    private final JdbcClient jdbc;
    private final TxRunner tx;
    private final EventTransport transport;

    @Scheduled(fixedDelayString = "${seatrush.messaging.poll:500ms}")
    void scheduled() {
        while (publishBatch() == BATCH) {
            log.debug("Outbox backlog, continuing");
        }
    }

    /** Returns the number of rows leased. */
    public int publishBatch() {
        List<Row> rows = tx.call(() -> jdbc.sql("""
                WITH due AS (
                    SELECT id FROM outbox_events
                    WHERE published_at IS NULL AND next_attempt_at <= now()
                    ORDER BY created_at LIMIT :batch FOR UPDATE SKIP LOCKED)
                UPDATE outbox_events o
                SET attempts = attempts + 1, next_attempt_at = now() + make_interval(secs => :lease)
                FROM due WHERE o.id = due.id
                RETURNING o.id, o.topic, o.message_key, o.payload::text AS payload""")
                .param("batch", BATCH).param("lease", LEASE_SECONDS)
                .query(Row.class).list());
        List<CompletableFuture<Void>> sends = rows.stream().map(this::send).toList();
        for (int i = 0; i < rows.size(); i++) {
            finish(rows.get(i), sends.get(i));
        }
        return rows.size();
    }

    private CompletableFuture<Void> send(Row row) {
        try {
            return transport.send(row.topic(), row.messageKey(), row.payload());
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    private void finish(Row row, CompletableFuture<Void> send) {
        try {
            send.get(12, TimeUnit.SECONDS);
            jdbc.sql("UPDATE outbox_events SET published_at = now(), last_error = NULL WHERE id = ?").param(row.id()).update();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.warn("Outbox event {} not published, will retry: {}", row.id(), e.toString());
            // Exponential backoff, capped at five minutes. Events are never dropped by the relay.
            jdbc.sql("""
                    UPDATE outbox_events SET last_error = left(:error, 500),
                        next_attempt_at = now() + make_interval(secs => least(300, power(2, least(attempts, 9))))
                    WHERE id = :id""").param("error", e.toString()).param("id", row.id()).update();
        }
    }

    @Scheduled(cron = "0 41 3 * * *")
    void purge() {
        jdbc.sql("DELETE FROM outbox_events WHERE published_at < now() - interval '7 days'").update();
        jdbc.sql("DELETE FROM processed_messages WHERE processed_at < now() - interval '30 days'").update();
    }
}
