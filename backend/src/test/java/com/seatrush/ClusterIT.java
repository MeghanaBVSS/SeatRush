package com.seatrush;

import static org.assertj.core.api.Assertions.assertThat;

import com.seatrush.events.Event;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;

/** A second copy of the application shares the databases with the first, as it would behind a load balancer. */
class ClusterIT extends IntegrationTest {
    private static ConfigurableApplicationContext second;
    @Autowired
    Environment env;

    private ConfigurableApplicationContext start() {
        List<String> args = new ArrayList<>(List.of("--server.port=0", "--management.server.port=0", "--spring.datasource.hikari.maximum-pool-size=8"));
        for (String key : List.of("spring.datasource.url", "spring.datasource.username", "spring.datasource.password", "spring.data.redis.host",
                "spring.data.redis.port", "spring.kafka.bootstrap-servers", "seatrush.auth.jwt-secret", "seatrush.waiting-room.token-secret",
                "seatrush.bookings.ticket-secret", "seatrush.payments.mock-webhook-secret", "seatrush.payments.mock-delay")) {
            args.add("--" + key + "=" + env.getProperty(key));
        }
        return new SpringApplicationBuilder(SeatRushApplication.class).run(args.toArray(String[]::new));
    }

    @BeforeEach
    void secondInstance() {
        if (second == null || !second.isActive()) {
            second = start();
        }
    }

    @AfterAll
    static void stop() {
        second.close();
    }

    private int otherPort() {
        return second.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
    }

    private Reply onOther(String path, Customer c, Object body, String... headers) {
        return new Remote(otherPort()).post(path, c, body, headers);
    }

    /** The same HTTP helper, pointed at the other instance. */
    private final class Remote {
        private final org.springframework.web.client.RestClient http;

        Remote(int port) {
            http = org.springframework.web.client.RestClient.builder().baseUrl("http://localhost:" + port)
                    .requestFactory(new org.springframework.http.client.JdkClientHttpRequestFactory()).defaultStatusHandler(s -> true, (q, s) -> { }).build();
        }

        Reply post(String path, Customer c, Object body, String... headers) {
            var spec = http.post().uri(path).header("Authorization", "Bearer " + c.token());
            for (int i = 0; i < headers.length; i += 2) {
                spec.header(headers[i], headers[i + 1]);
            }
            var r = spec.contentType(org.springframework.http.MediaType.APPLICATION_JSON).body(json.writeValueAsString(body)).retrieve().toEntity(String.class);
            return new Reply(r.getStatusCode().value(), r.getBody() == null ? null : json.readTree(r.getBody()), r.getHeaders());
        }
    }

    @Test
    void aBrowserOnOneInstanceSeesSeatsTakenOnTheOther() throws Exception {
        Event e = event();
        BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        HttpClient client = HttpClient.newHttpClient();
        try {
            client.newWebSocketBuilder().header("Origin", "http://localhost:5173")
                    .buildAsync(URI.create("ws://localhost:" + port + "/ws/events/" + e.getId()), new WebSocket.Listener() {
                        @Override
                        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                            messages.add(data.toString());
                            ws.request(1);
                            return null;
                        }
                    }).get(10, TimeUnit.SECONDS);
            long seat = seats(e.getId()).getFirst();
            assertThat(onOther("/api/reservations", customer(), Map.of("eventId", e.getId(), "seatIds", List.of(seat)), "Idempotency-Key", key()).status()).isEqualTo(201);
            assertThat(messages.poll(5, TimeUnit.SECONDS)).contains("HELD").contains(String.valueOf(seat));
        } finally {
            client.shutdownNow();
        }
    }

    @Test
    void twoInstancesNeverSellTheSameSeat() throws Exception {
        Event e = event();
        List<Long> three = seats(e.getId()).subList(0, 3);
        List<Callable<Integer>> attempts = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            Customer c = customer();
            long seat = three.get(i % 3);
            boolean here = i % 2 == 0;
            attempts.add(() -> (here ? reserve(c, e.getId(), List.of(seat), key())
                    : onOther("/api/reservations", c, Map.of("eventId", e.getId(), "seatIds", List.of(seat)), "Idempotency-Key", key())).status());
        }
        assertThat(together(attempts)).filteredOn(s -> s == 201).hasSize(3);
        assertBooksBalance(e.getId());
    }

    @Test
    void anInstanceThatStopsMidPaymentLosesNothing() {
        Event e = event();
        Customer c = customer();
        String reservation = onOther("/api/reservations", c, Map.of("eventId", e.getId(), "seatIds", seats(e.getId()).subList(0, 2)), "Idempotency-Key", key()).text("id");
        String payment = onOther("/api/payments", c, Map.of("reservationId", reservation), "Idempotency-Key", key()).text("id");
        onOther("/api/payments/" + payment + "/mock", c, Map.of("choice", "DELAY"));
        second.close(); // the customer has paid, and the instance that served them is gone

        eventually("the surviving instance completes the booking", () -> "SUCCEEDED".equals(get("/api/payments/" + payment, c).text("status")));
        assertThat(count("FROM bookings WHERE reservation_id = ?", UUID.fromString(reservation))).isEqualTo(1);
        eventually("the customer is told once", () -> count("FROM notifications WHERE user_id = ?", c.id()) == 1);
        assertBooksBalance(e.getId());
    }
}
