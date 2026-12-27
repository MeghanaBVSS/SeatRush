package com.seatrush.inventory;

import com.seatrush.common.Breakers;
import com.seatrush.common.SeatRushProperties;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.databind.json.JsonMapper;

/**
 * Pushes committed seat changes to browsers. Changes travel over Redis pub/sub, so a browser sees them
 * whichever instance made them. Clients refetch availability on reconnect, so a lost push is harmless.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class SeatUpdates extends TextWebSocketHandler {
    private static final String CHANNEL = "seat-updates";
    private static final Pattern PATH = Pattern.compile("/ws/events/([0-9a-fA-F-]{36})");

    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final Breakers breakers;
    private final Map<UUID, Set<WebSocketSession>> viewers = new ConcurrentHashMap<>();
    private final Map<String, WebSocketSession> decorated = new ConcurrentHashMap<>();

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onCommit(SeatsChanged change) {
        String payload = json.writeValueAsString(change);
        try {
            breakers.redis(() -> redis.convertAndSend(CHANNEL, payload));
        } catch (DataAccessException e) {
            broadcast(payload); // still reaches this instance's viewers
        }
    }

    private void broadcast(String payload) {
        SeatsChanged change = json.readValue(payload, SeatsChanged.class);
        TextMessage message = new TextMessage(payload);
        for (WebSocketSession session : viewers.getOrDefault(change.eventId(), Set.of())) {
            try {
                session.sendMessage(message);
            } catch (IOException | RuntimeException e) {
                log.debug("Dropping slow or closed viewer {}", session.getId());
                afterConnectionClosed(session, CloseStatus.SESSION_NOT_RELIABLE);
            }
        }
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession raw) throws IOException {
        UUID event = eventId(raw.getUri());
        if (event == null) {
            raw.close(CloseStatus.BAD_DATA);
            return;
        }
        WebSocketSession session = new ConcurrentWebSocketSessionDecorator(raw, 2_000, 64 * 1024);
        decorated.put(raw.getId(), session);
        viewers.computeIfAbsent(event, k -> ConcurrentHashMap.newKeySet()).add(session);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession raw, CloseStatus status) {
        WebSocketSession session = decorated.remove(raw.getId());
        UUID event = eventId(raw.getUri());
        if (session != null && event != null) {
            viewers.computeIfPresent(event, (k, set) -> {
                set.remove(session);
                return set.isEmpty() ? null : set;
            });
        }
    }

    private static UUID eventId(URI uri) {
        Matcher m = uri == null ? null : PATH.matcher(uri.getPath());
        return m != null && m.matches() ? UUID.fromString(m.group(1)) : null;
    }

    @Configuration
    @EnableWebSocket
    @RequiredArgsConstructor
    static class Config implements WebSocketConfigurer {
        private final SeatUpdates handler;
        private final SeatRushProperties props;

        @Override
        public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
            registry.addHandler(handler, "/ws/events/{eventId}").setAllowedOrigins(props.allowedOrigins().toArray(String[]::new));
        }

        @Bean
        RedisMessageListenerContainer seatUpdateSubscription(RedisConnectionFactory connections) {
            RedisMessageListenerContainer container = new RedisMessageListenerContainer();
            container.setConnectionFactory(connections);
            container.addMessageListener((message, pattern) ->
                    handler.broadcast(new String(message.getBody(), StandardCharsets.UTF_8)), new ChannelTopic(CHANNEL));
            return container;
        }
    }
}
