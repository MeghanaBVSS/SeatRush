package com.seatrush.messaging;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Writes events in the caller's transaction, so an event exists if and only if the state change committed. */
@Component
@RequiredArgsConstructor
public class Outbox {
    private final JdbcClient jdbc;
    private final JsonMapper json;

    @Transactional(propagation = Propagation.MANDATORY)
    public void append(String topic, String key, String type, Map<String, Object> data) {
        EventMessage message = new EventMessage(UUID.randomUUID(), type, Instant.now(), data);
        jdbc.sql("INSERT INTO outbox_events (id, topic, message_key, type, payload) VALUES (?, ?, ?, ?, ?::jsonb)")
                .params(message.id(), topic, key, type, json.writeValueAsString(message))
                .update();
    }
}
