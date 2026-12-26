package com.seatrush.messaging;

import java.util.concurrent.CompletableFuture;

public interface EventTransport {
    CompletableFuture<Void> send(String topic, String key, String payload);
}
