package com.seatrush.messaging;

/** A consumer of domain events. Called inside a transaction that also records the message id. */
public interface EventHandler {
    /** Stable name, used for the consumer group and for deduplication. */
    String consumer();

    void handle(EventMessage message);
}
