package com.seatrush;

import static org.assertj.core.api.Assertions.assertThat;

import com.seatrush.events.Event;
import com.seatrush.messaging.EventDispatcher;
import com.seatrush.messaging.EventTransport;
import com.seatrush.messaging.Outbox;
import com.seatrush.messaging.OutboxRelay;
import com.seatrush.messaging.Topics;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.util.ReflectionTestUtils;

class MessagingIT extends IntegrationTest {
    @Autowired
    KafkaTemplate<String, String> kafka;
    @Autowired
    KafkaListenerEndpointRegistry listeners;
    @Autowired
    Outbox outbox;
    @Autowired
    OutboxRelay relay;
    @Autowired
    EventTransport transport;
    @Autowired
    EventDispatcher dispatcher;

    @AfterEach
    void restoreTransport() {
        ReflectionTestUtils.setField(relay, "transport", transport);
    }

    /** On Java 21 a polling consumer pins its carrier, so consumers on virtual threads can starve HTTP requests. */
    @Test
    void consumersDoNotRunOnVirtualThreads() {
        assertThat(listeners.getListenerContainers()).hasSize(3).allSatisfy(container ->
                assertThat(CompletableFuture.supplyAsync(() -> Thread.currentThread().isVirtual(),
                        container.getContainerProperties().getListenerTaskExecutor()).join()).isFalse());
    }

    @Test
    void duplicateDeliveryCreatesOneNotificationAndOneHistoryEntry() {
        Event e = event();
        Customer c = customer();
        book(c, e.getId(), seats(e.getId()).subList(0, 1));
        eventually("the first delivery arrives", () -> count("FROM notifications WHERE user_id = ?", c.id()) == 1);
        String payload = jdbc.sql("SELECT payload::text FROM outbox_events WHERE type = 'BookingConfirmed' AND payload->'data'->>'userId' = ?")
                .param(c.id().toString()).query(String.class).single();
        for (int i = 0; i < 5; i++) {
            kafka.send(Topics.BOOKINGS, "again", payload).join();
        }
        String marker = sendMarker(c); // processed after the duplicates, because it shares their partition key
        eventually("the marker arrives", () -> count("FROM audit_log WHERE subject = ?", marker) == 1);
        assertThat(count("FROM notifications WHERE user_id = ? AND title LIKE 'You''re going%'", c.id())).isEqualTo(1);
        String reference = json.readTree(payload).at("/data/reference").asString();
        assertThat(count("FROM audit_log WHERE action = 'BookingConfirmed' AND subject = ?", reference)).isEqualTo(1);
        assertThat(dispatcher.dispatch("audit", payload)).isFalse();
    }

    @Test
    void eventsSurviveABrokerOutageAndArePublishedAfterwards() {
        AtomicBoolean down = new AtomicBoolean(true);
        ReflectionTestUtils.setField(relay, "transport", (EventTransport) (topic, key, payload) ->
                down.get() ? CompletableFuture.failedFuture(new IllegalStateException("broker down")) : transport.send(topic, key, payload));
        Event e = event();
        Customer c = customer();
        String booking = book(c, e.getId(), seats(e.getId()).subList(0, 1));
        assertThat(booking).as("sales continue without Kafka").isNotNull();
        String mine = "FROM outbox_events WHERE payload->'data'->>'userId' = ? AND ";
        eventually("a send has failed", () -> count(mine + "last_error LIKE '%broker down%'", c.id().toString()) >= 1);
        assertThat(count(mine + "published_at IS NOT NULL", c.id().toString())).isZero();

        down.set(false);
        eventually("the backlog is published", () -> count(mine + "published_at IS NULL", c.id().toString()) == 0);
        eventually("the customer is notified once", () -> count("FROM notifications WHERE user_id = ?", c.id()) == 1);
    }

    @Test
    void rolledBackBusinessChangeLeavesNoEvent() {
        String key = key();
        try {
            tx.run(() -> {
                outbox.append(Topics.BOOKINGS, key, "BookingConfirmed", Map.of());
                throw new IllegalArgumentException("rollback");
            });
        } catch (IllegalArgumentException expected) {
            // the point of the test
        }
        assertThat(count("FROM outbox_events WHERE message_key = ?", key)).isZero();
    }

    @Test
    void poisonMessagesGoToTheDeadLetterTopicAndDoNotBlockOthers() {
        Customer c = customer();
        String poison = "not json " + key();
        kafka.send(Topics.BOOKINGS, "again", poison).join();
        // valid JSON whose handler always fails, because the user does not exist
        String failing = json.writeValueAsString(Map.of("id", UUID.randomUUID(), "type", "BookingConfirmed", "occurredAt", "2030-01-01T00:00:00Z",
                "data", Map.of("userId", UUID.randomUUID(), "bookingId", key(), "reference", "SR-POISON", "eventTitle", "x")));
        kafka.send(Topics.BOOKINGS, "again", failing).join();
        String marker = sendMarker(c);
        eventually("later messages still arrive", () -> count("FROM audit_log WHERE subject = ?", marker) == 1);
        eventually("both are dead-lettered", () -> count("FROM dead_letters WHERE payload IN (?, ?)", poison, failing) >= 2);
        assertThat(count("FROM processed_messages WHERE consumer = 'notifications' AND message_id = ?::uuid", json.readTree(failing).get("id").asString()))
                .as("failed effect is rolled back together with its marker").isZero();
    }

    @Test
    void anOperatorCanReplayADeadLetterOnceTheCauseIsFixed() {
        Customer admin = administrator();
        UUID late = UUID.randomUUID();
        String message = json.writeValueAsString(Map.of("id", UUID.randomUUID(), "type", "BookingConfirmed", "occurredAt", "2030-01-01T00:00:00Z",
                "data", Map.of("userId", late, "bookingId", key(), "reference", "SR-LATE", "eventTitle", "Late show")));
        kafka.send(Topics.BOOKINGS, "again", message).join();
        eventually("the message is dead-lettered", () -> count("FROM dead_letters WHERE payload = ?", message) == 1);
        long id = jdbc.sql("SELECT id FROM dead_letters WHERE payload = ?").param(message).query(Long.class).single();
        assertThat(jdbc.sql("SELECT consumer FROM dead_letters WHERE id = ?").param(id).query(String.class).single()).isEqualTo("notifications");
        String path = "/api/admin/dead-letters/" + id;

        assertThat(post(path + "/replay", customer(), null).status()).isEqualTo(403);
        assertThat(post(path + "/replay", admin, null).code()).isEqualTo("REPLAY_FAILED");
        assertThat(count("FROM dead_letters WHERE id = ? AND resolution IS NULL", id)).as("a failed replay changes nothing").isEqualTo(1);

        jdbc.sql("INSERT INTO users (id, email, password_hash, full_name, role, created_at) VALUES (?, ?, '{x}', 'Late', 'CUSTOMER', now())").params(late, late + "@example.test").update();
        assertThat(post(path + "/replay", admin, null).status()).isEqualTo(204);
        assertThat(count("FROM notifications WHERE user_id = ?", late)).isEqualTo(1);
        assertThat(post(path + "/replay", admin, null).code()).isEqualTo("ALREADY_RESOLVED");
        assertThat(get("/api/admin/reliability", admin).body().get("breakers")).hasSize(3);
    }

    @Test
    void severalRelaysNeverSkipEvents() throws Exception {
        String key = key();
        for (int i = 0; i < 300; i++) {
            tx.run(() -> outbox.append(Topics.PAYMENTS, key, "PaymentCompleted", Map.of("paymentId", UUID.randomUUID().toString(), "userId", key)));
        }
        together(List.<java.util.concurrent.Callable<Integer>>of(relay::publishBatch, relay::publishBatch, relay::publishBatch));
        eventually("all are published", () -> count("FROM outbox_events WHERE message_key = ? AND published_at IS NULL", key) == 0);
        eventually("all are consumed once", () -> count("FROM audit_log WHERE details->>'userId' = ?", key) == 300);
    }

    private String sendMarker(Customer c) {
        String subject = "marker-" + key();
        kafka.send(Topics.BOOKINGS, "again", json.writeValueAsString(Map.of("id", UUID.randomUUID(), "type", "Marker",
                "occurredAt", "2030-01-01T00:00:00Z", "data", Map.of("reference", subject, "userId", c.id())))).join();
        return subject;
    }
}
