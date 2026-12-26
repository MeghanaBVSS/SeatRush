package com.seatrush.messaging;

import java.util.concurrent.CompletableFuture;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Low-memory local profile: same outbox and same idempotent handlers, without a broker. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "seatrush.messaging.transport", havingValue = "in-process")
class InProcessTransport implements EventTransport {
    private final EventDispatcher dispatcher;

    @Override
    public CompletableFuture<Void> send(String topic, String key, String payload) {
        dispatcher.consumers().forEach(consumer -> dispatcher.dispatch(consumer, payload));
        return CompletableFuture.completedFuture(null);
    }
}
