package com.seatrush.messaging;

import com.seatrush.common.ApiException;
import com.seatrush.common.Breakers;
import com.seatrush.common.TxRunner;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** What an operator needs when messages are stuck: what is waiting, why, and a safe way to run it again. */
@Service
@RequiredArgsConstructor
public class Reliability {
    public record OutboxState(long pending, long failing, Long oldestSeconds, Long averageDelayMs) {}
    public record Stuck(UUID id, String topic, String type, int attempts, String lastError, Instant createdAt, Instant nextAttemptAt) {}
    public record DeadLetter(long id, String topic, String consumer, String payload, String error, Instant receivedAt, String resolution, Instant resolvedAt) {}
    public record Report(List<Breakers.State> breakers, OutboxState outbox, List<Stuck> stuck, List<DeadLetter> deadLetters) {}

    private record Letter(String consumer, String payload, String resolution) {}

    private final JdbcClient jdbc;
    private final TxRunner tx;
    private final EventDispatcher dispatcher;
    private final Breakers breakers;

    public Report report() {
        OutboxState outbox = jdbc.sql("""
                SELECT count(*) FILTER (WHERE published_at IS NULL) AS pending,
                       count(*) FILTER (WHERE published_at IS NULL AND last_error IS NOT NULL) AS failing,
                       extract(epoch FROM now() - min(created_at) FILTER (WHERE published_at IS NULL))::bigint AS oldest_seconds,
                       (avg(extract(epoch FROM published_at - created_at)) FILTER (WHERE published_at > now() - interval '5 minutes') * 1000)::bigint AS average_delay_ms
                FROM outbox_events""").query(OutboxState.class).single();
        List<Stuck> stuck = jdbc.sql("""
                SELECT id, topic, type, attempts, last_error, created_at, next_attempt_at FROM outbox_events
                WHERE published_at IS NULL AND last_error IS NOT NULL ORDER BY created_at LIMIT 20""").query(Stuck.class).list();
        List<DeadLetter> letters = jdbc.sql("""
                SELECT id, topic, consumer, left(payload, 2000) AS payload, error, received_at, resolution, resolved_at FROM dead_letters
                ORDER BY resolved_at IS NOT NULL, id DESC LIMIT 50""").query(DeadLetter.class).list();
        return new Report(breakers.states(), outbox, stuck, letters);
    }

    /** Brings waiting retries forward, for use after a broker is back. */
    public int retryNow() {
        return jdbc.sql("UPDATE outbox_events SET next_attempt_at = now() WHERE published_at IS NULL AND last_error IS NOT NULL").update();
    }

    /**
     * Runs a dead letter through its consumer again. The handler, its processed-message marker and the resolution commit
     * together, so a replay that fails changes nothing and a repeated one has no second effect.
     */
    public void replay(long id) {
        try {
            tx.run(() -> {
                Letter letter = open(id);
                List<String> consumers = letter.consumer() == null ? List.copyOf(dispatcher.consumers()) : List.of(letter.consumer());
                consumers.forEach(c -> dispatcher.dispatch(c, letter.payload()));
                resolve(id, "REPLAYED");
            });
        } catch (ApiException e) {
            throw e;
        } catch (RuntimeException e) {
            throw ApiException.conflict("REPLAY_FAILED", "The message failed again: " + e.getClass().getSimpleName() + ". Nothing was changed.");
        }
    }

    public void discard(long id) {
        tx.run(() -> {
            open(id);
            resolve(id, "DISCARDED");
        });
    }

    private Letter open(long id) {
        Letter letter = jdbc.sql("SELECT consumer, payload, resolution FROM dead_letters WHERE id = ? FOR UPDATE").param(id)
                .query(Letter.class).optional().orElseThrow(() -> ApiException.notFound("Dead letter"));
        if (letter.resolution() != null) {
            throw ApiException.conflict("ALREADY_RESOLVED", "This message was already dealt with");
        }
        return letter;
    }

    private void resolve(long id, String resolution) {
        jdbc.sql("UPDATE dead_letters SET resolved_at = now(), resolution = ? WHERE id = ?").params(resolution, id).update();
    }
}
