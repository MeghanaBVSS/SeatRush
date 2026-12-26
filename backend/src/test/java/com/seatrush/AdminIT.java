package com.seatrush;

import static org.assertj.core.api.Assertions.assertThat;

import com.seatrush.events.Event;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class AdminIT extends IntegrationTest {
    @Test
    void createPublishRepriceAndBlock() {
        Customer admin = administrator();
        String venue = post("/api/admin/venues", admin, Map.of("name", "New Hall", "city", "Lisbon", "address", "Rua 1", "timeZone", "Europe/Lisbon", "layout", "CLUB")).text("id");
        Instant start = Instant.now().plus(20, ChronoUnit.DAYS);
        Map<String, Object> event = new java.util.HashMap<>(Map.of("title", "Óperá <script>alert(1)</script>", "tagline", "t", "description", "d",
                "category", "LIVE", "startsAt", start, "doorsAt", start.minusSeconds(3600), "durationMinutes", 90, "ageLimit", "All ages",
                "imageKey", "circus", "featured", false));
        event.putAll(Map.of("waitingRoom", false, "admissionRatePerMin", 60, "maxActiveSessions", 10, "maxSeatsPerOrder", 4));
        Reply created = post("/api/admin/events", admin, Map.of("venueId", venue, "event", event,
                "tiers", List.of(Map.of("name", "Front", "priceCents", 9000), Map.of("name", "Rear", "priceCents", 4000))));
        assertThat(created.status()).as(String.valueOf(created.body())).isEqualTo(201);
        String id = created.text("id");
        assertThat(created.text("slug")).startsWith("opera-script-alert-1-script-");
        assertThat(get("/api/events/" + id, null).status()).as("drafts are hidden").isEqualTo(404);
        assertThat(get("/api/events/" + id + "/seat-map", null).status()).isEqualTo(404);

        assertThat(post("/api/admin/events/" + id + "/status", admin, Map.of("status", "ON_SALE")).status()).isEqualTo(204);
        Reply detail = get("/api/events/" + id, null);
        assertThat(detail.body().at("/event/seatsTotal").asInt()).isEqualTo(100);
        assertThat(detail.headers().getContentType().toString()).startsWith("application/json");

        List<Long> s = seats(UUID.fromString(id));
        assertThat(post("/api/admin/events/" + id + "/seats/block", admin, Map.of("seatIds", s.subList(0, 3), "blocked", true)).body().get("changed").asInt()).isEqualTo(3);
        assertThat(reserve(customer(), UUID.fromString(id), s.subList(0, 1), key()).code()).isEqualTo("SEATS_UNAVAILABLE");

        Customer c = customer();
        assertThat(reserve(c, UUID.fromString(id), s.subList(3, 4), key()).body().get("totalCents").asInt()).isEqualTo(9000);
        String tier = detail.body().at("/tiers/0/id").asString();
        assertThat(call(HttpMethod.PUT, "/api/admin/events/" + id + "/tiers/" + tier, admin, Map.of("name", "Front", "priceCents", 12_000)).status()).isEqualTo(204);
        assertThat(get("/api/reservations?eventId=" + id, c).body().get("totalCents").asInt()).as("quoted price is kept").isEqualTo(9000);
        assertThat(reserve(customer(), UUID.fromString(id), s.subList(4, 5), key()).body().get("totalCents").asInt()).isEqualTo(12_000);
        assertThat(count("FROM audit_log WHERE action IN ('EventCreated', 'EventStatusChanged', 'PriceChanged', 'SeatsBlocked') AND actor = ?", "admin:" + admin.id())).isEqualTo(4);
    }

    @Test
    void dashboardNumbersFollowTheBooks() {
        Customer admin = administrator();
        Event e = event();
        long before = get("/api/admin/overview", admin).body().at("/totals/revenueCents").asLong();
        book(customer(), e.getId(), seats(e.getId()).subList(0, 2));
        Reply after = get("/api/admin/overview", admin);
        assertThat(after.body().at("/totals/revenueCents").asLong() - before).isEqualTo(10_000);
        assertThat(after.body().get("daily")).hasSize(14);
        assertThat(after.body().get("live")).hasSize(30);
    }

    @Test
    void seatChangesReachOpenBrowsersAndForeignOriginsAreRefused() throws Exception {
        Event e = event();
        BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        WebSocket.Listener listener = new WebSocket.Listener() {
            @Override
            public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                messages.add(data.toString());
                ws.request(1);
                return null;
            }
        };
        URI uri = URI.create("ws://localhost:" + port + "/ws/events/" + e.getId());
        HttpClient client = HttpClient.newHttpClient();
        try {
            WebSocket ws = client.newWebSocketBuilder().header("Origin", "http://localhost:5173").buildAsync(uri, listener).get(10, TimeUnit.SECONDS);
            long seat = seats(e.getId()).getFirst();
            String reservation = reserve(customer(), e.getId(), List.of(seat), key()).text("id");
            assertThat(messages.poll(5, TimeUnit.SECONDS)).contains("HELD").contains(String.valueOf(seat));
            lapse(reservation);
            assertThat(messages.poll(10, TimeUnit.SECONDS)).contains("AVAILABLE");
            ws.abort();
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> client.newWebSocketBuilder().header("Origin", "https://evil.example")
                    .buildAsync(uri, listener).get(10, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class);
        } finally {
            client.shutdownNow(); // close() would wait for the sockets, also after a failed assertion
        }
    }
}
