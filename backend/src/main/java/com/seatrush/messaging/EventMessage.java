package com.seatrush.messaging;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Envelope for every domain event. {@code id} is the deduplication key for consumers. */
public record EventMessage(UUID id, String type, Instant occurredAt, Map<String, Object> data) {
    public String text(String field) {
        Object value = data.get(field);
        return value == null ? null : value.toString();
    }

    public UUID uuid(String field) {
        String value = text(field);
        return value == null ? null : UUID.fromString(value);
    }
}
