package com.seatrush;

import static org.assertj.core.api.Assertions.assertThat;

import com.seatrush.events.Event;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

class DiscoveryIT extends IntegrationTest {
    private static List<Long> ids(JsonNode option) {
        return option.get("seatIds").valueStream().map(JsonNode::asLong).toList();
    }

    @Test
    void suggestedSeatsCanBeHeldAndDisappearOnceTheyAreGone() throws Exception {
        Event e = event();
        Customer c = customer();
        String path = "/api/events/" + e.getId() + "/seat-options?party=4";
        JsonNode best = get(path, null).body().get(0);
        assertThat(best.get("together").asBoolean()).isTrue();

        assertThat(post("/api/reservations", c, Map.of("eventId", e.getId(), "seatIds", ids(best), "expectedTotalCents", best.get("totalCents").asInt()),
                "Idempotency-Key", key()).status()).isEqualTo(201);
        Thread.sleep(1_100); // suggestions are cached for a second
        assertThat(get(path, null).body().valueStream().flatMap(o -> ids(o).stream()).toList()).doesNotContainAnyElementsOf(ids(best));
        assertThat(get(path + "&maxTotalCents=100", null).body()).isEmpty();
        assertThat(get("/api/events/" + e.getId() + "/seat-options?party=0", null).status()).isEqualTo(400);
    }

    @Test
    void favouritesBelongToOnePerson() {
        Event e = event();
        Customer c = customer();
        String path = "/api/favourites/" + e.getId();
        assertThat(call(HttpMethod.PUT, path, c, null).status()).isEqualTo(204);
        assertThat(call(HttpMethod.PUT, path, c, null).status()).isEqualTo(204);
        assertThat(get("/api/favourites", c).body()).hasSize(1);
        assertThat(get("/api/favourites/events", c).body().get("items").get(0).get("id").asString()).isEqualTo(e.getId().toString());
        assertThat(get("/api/favourites", customer()).body()).isEmpty();
        assertThat(get("/api/favourites", null).status()).isEqualTo(401);
        assertThat(call(HttpMethod.DELETE, path, c, null).status()).isEqualTo(204);
        assertThat(get("/api/favourites", c).body()).isEmpty();
    }

    @Test
    void searchForgivesTyposAndCanAskForEnoughSeats() {
        Event e = event();
        jdbc.sql("UPDATE events SET title = 'Philharmonic Moonrise' WHERE id = ?").param(e.getId()).update();
        assertThat(get("/api/events?q=philharmnic", null).body().get("items").toString()).contains(e.getId().toString());
        assertThat(get("/api/events?q=zzzzqqqq", null).body().get("items")).isEmpty();
        jdbc.sql("UPDATE event_seats SET status = 'BLOCKED' WHERE event_id = ? AND id <> (SELECT min(id) FROM event_seats WHERE event_id = ?)")
                .params(e.getId(), e.getId()).update();
        assertThat(get("/api/events?q=moonrise&seats=1", null).body().get("items")).hasSize(1);
        assertThat(get("/api/events?q=moonrise&seats=2", null).body().get("items")).isEmpty();
    }

    @Test
    void aFlashSaleChangesWhatIsChargedAndNeverSurprisesTheCustomer() {
        Event e = event();
        Customer c = customer();
        long seat = seats(e.getId()).getFirst();
        int base = jdbc.sql("SELECT t.price_cents FROM event_seats s JOIN price_tiers t ON t.id = s.tier_id WHERE s.id = ?").param(seat).query(Integer.class).single();
        jdbc.sql("""
                INSERT INTO flash_sales (id, event_id, tier_id, percent_off, starts_at, ends_at)
                SELECT ?, event_id, id, 25, now() - interval '1 minute', now() + interval '1 hour' FROM price_tiers WHERE event_id = ?
                AND id = (SELECT tier_id FROM event_seats WHERE id = ?)""").params(UUID.randomUUID(), e.getId(), seat).update();

        Map<String, Object> stale = Map.of("eventId", e.getId(), "seatIds", List.of(seat), "expectedTotalCents", base);
        assertThat(post("/api/reservations", c, stale, "Idempotency-Key", key()).code()).isEqualTo("PRICE_CHANGED");
        assertThat(seatStatus(seat)).isEqualTo("AVAILABLE");

        Reply hold = reserve(c, e.getId(), List.of(seat), key());
        assertThat(hold.body().get("totalCents").asInt()).isEqualTo(base * 3 / 4);
        jdbc.sql("DELETE FROM flash_sales WHERE event_id = ?").param(e.getId()).update();
        // The hold keeps the price it was quoted, although the sale is over.
        assertThat(startPayment(c, hold.text("id")).body().get("amountCents").asInt()).isEqualTo(base * 3 / 4);
        assertThat(get("/api/events?flash=true", null).status()).isEqualTo(200);
    }
}
