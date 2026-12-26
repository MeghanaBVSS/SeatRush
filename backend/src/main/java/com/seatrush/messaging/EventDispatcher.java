package com.seatrush.messaging;

import com.seatrush.common.TxRunner;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Delivery is at-least-once; recording the message id with the effect makes the effect idempotent. */
@Component
public class EventDispatcher {
    private final JdbcClient jdbc;
    private final TxRunner tx;
    private final JsonMapper json;
    private final Map<String, EventHandler> handlers;

    EventDispatcher(JdbcClient jdbc, TxRunner tx, JsonMapper json, List<EventHandler> handlers) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.json = json;
        this.handlers = handlers.stream().collect(Collectors.toMap(EventHandler::consumer, Function.identity()));
    }

    /** Returns false when the message had already been processed by this consumer. */
    public boolean dispatch(String consumer, String payload) {
        EventMessage message = json.readValue(payload, EventMessage.class);
        return tx.call(() -> {
            int inserted = jdbc.sql("INSERT INTO processed_messages (consumer, message_id) VALUES (?, ?) ON CONFLICT DO NOTHING")
                    .params(consumer, message.id()).update();
            if (inserted == 0) {
                return false;
            }
            handlers.get(consumer).handle(message);
            return true;
        });
    }

    Collection<String> consumers() {
        return handlers.keySet();
    }
}
