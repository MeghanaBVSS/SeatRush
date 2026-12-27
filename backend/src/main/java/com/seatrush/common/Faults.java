package com.seatrush.common;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Failures that the Engineering Lab switches on for its own event. They live in this instance's memory, are tied to one
 * event id and are empty unless a lab run is in progress, so they cannot touch real sales.
 */
@Component
public class Faults {
    public enum Kind { REDIS_DOWN, BROKER_DOWN }

    private final Map<UUID, Set<Kind>> active = new ConcurrentHashMap<>();

    public void set(UUID labEvent, Set<Kind> kinds) {
        if (kinds.isEmpty()) {
            active.remove(labEvent);
        } else {
            active.put(labEvent, Set.copyOf(kinds));
        }
    }

    public boolean on(Kind kind, UUID event) {
        return active.getOrDefault(event, Set.of()).contains(kind);
    }

    /** For messages, which carry the event id only inside their payload. */
    public boolean onPayload(Kind kind, String payload) {
        return !active.isEmpty() && active.entrySet().stream().anyMatch(e -> e.getValue().contains(kind) && payload.contains(e.getKey().toString()));
    }
}
