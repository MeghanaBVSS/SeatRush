package com.seatrush;

import static org.assertj.core.api.Assertions.assertThat;

import com.seatrush.events.Event;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

class OrganizerIT extends IntegrationTest {
    private static Map<String, Object> section(String name, int x, int y) {
        return Map.ofEntries(Map.entry("name", name), Map.entry("shape", "BLOCK"), Map.entry("priceRank", 1), Map.entry("rows", 5), Map.entry("seatsPerRow", 8),
                Map.entry("x", x), Map.entry("y", y), Map.entry("rotation", 10), Map.entry("radius", 200), Map.entry("fromAngle", 60), Map.entry("toAngle", 120), Map.entry("accessible", true));
    }

    private JsonNode tiers(Customer admin, Event e) {
        return get("/api/admin/events/" + e.getId(), admin).body().get("tiers");
    }

    @Test
    void aBuiltVenueIsSavedExactlyAsPreviewed() {
        Customer admin = administrator();
        List<Map<String, Object>> plan = List.of(section("West", 300, 260), section("East", 700, 260));
        assertThat(post("/api/admin/venues/preview", admin, Map.of("sections", plan)).body().get("sections")).hasSize(2);
        assertThat(post("/api/admin/venues/preview", admin, Map.of("sections", List.of(section("A", 300, 260), section("B", 310, 265)))).code()).isEqualTo("VENUE_LAYOUT");
        Reply venue = post("/api/admin/venues/custom", admin, Map.of("name", "Built", "city", "Porto", "address", "Rua 2", "timeZone", "Europe/Lisbon", "sections", plan));
        assertThat(venue.status()).as(String.valueOf(venue.body())).isEqualTo(201);
        assertThat(count("FROM venue_seats s JOIN venue_sections x ON x.id = s.section_id WHERE x.venue_id = ?::uuid", venue.text("id"))).isEqualTo(80);
        assertThat(post("/api/admin/venues/preview", customer(), Map.of("sections", plan)).status()).isEqualTo(403);
    }

    @Test
    void movingSeatsToAnotherZoneChangesTheirPriceButNotSoldOnes() {
        Customer admin = administrator();
        Event e = event();
        List<Long> seats = seats(e.getId());
        book(customer(), e.getId(), seats.subList(0, 1));
        String base = "/api/admin/events/" + e.getId();
        String vip = post(base + "/tiers", admin, Map.of("name", "VIP", "priceCents", 20_000)).text("id");
        assertThat(post(base + "/seats/zone", admin, Map.of("tierId", vip, "seatIds", seats.subList(0, 3))).body().get("changed").asInt()).isEqualTo(2);
        assertThat(reserve(customer(), e.getId(), seats.subList(1, 3), key()).body().get("totalCents").asInt()).isEqualTo(40_000);
        Event other = event();
        assertThat(post("/api/admin/events/" + other.getId() + "/seats/zone", admin, Map.of("tierId", vip, "seatIds", seats(other.getId()).subList(0, 1))).status()).isEqualTo(404);
    }

    @Test
    void flashSalesCannotOverlapAndCanBeEndedEarly() {
        Customer admin = administrator();
        Event e = event();
        JsonNode tier = tiers(admin, e).get(0);
        String base = "/api/admin/events/" + e.getId() + "/flash-sales";
        Map<String, Object> sale = Map.of("tierId", tier.get("id").asString(), "percentOff", 20, "startsAt", Instant.now().minusSeconds(5), "endsAt", Instant.now().plusSeconds(3600));
        String id = post(base, admin, sale).text("id");
        assertThat(post(base, admin, sale).code()).isEqualTo("SALE_OVERLAP");
        assertThat(tiers(admin, e).get(0).get("priceCents").asInt()).isEqualTo(tier.get("priceCents").asInt() * 4 / 5);
        assertThat(get("/api/events/" + e.getId(), null).body().get("event").get("discountPercent").asInt()).isEqualTo(20);
        assertThat(get(base, admin).body().get(0).get("state").asString()).isEqualTo("LIVE");
        assertThat(call(HttpMethod.DELETE, base + "/" + id, admin, null).status()).isEqualTo(204);
        assertThat(tiers(admin, e).get(0).get("priceCents").asInt()).isEqualTo(tier.get("priceCents").asInt());
        assertThat(post(base, admin, Map.of("tierId", tier.get("id").asString(), "percentOff", 95, "startsAt", Instant.now(), "endsAt", Instant.now().plusSeconds(60))).status()).isEqualTo(400);
    }

    @Test
    void insightMatchesTheBooks() {
        Customer admin = administrator();
        Event e = event();
        book(customer(), e.getId(), seats(e.getId()).subList(0, 2));
        reserve(customer(), e.getId(), seats(e.getId()).subList(5, 6), key());
        JsonNode insight = get("/api/admin/events/" + e.getId() + "/insight", admin).body();
        long paid = jdbc.sql("SELECT sum(total_cents) FROM bookings WHERE event_id = ?").param(e.getId()).query(Long.class).single();
        assertThat(insight.get("sections").valueStream().mapToLong(s -> s.get("revenueCents").asLong()).sum()).isEqualTo(paid);
        assertThat(insight.get("tiers").valueStream().mapToLong(s -> s.get("sold").asLong()).sum()).isEqualTo(2);
        assertThat(insight.get("days").valueStream().mapToLong(s -> s.get("revenueCents").asLong()).sum()).isEqualTo(paid);
        assertThat(insight.get("funnel").get("holds").asInt()).isEqualTo(2);
        assertThat(insight.get("funnel").get("bookings").asInt()).isEqualTo(1);
    }

    @Test
    void doorStaffAreManagedPerVenue() {
        Customer admin = administrator();
        Customer staff = customer();
        Event e = event();
        String path = "/api/admin/venues/" + e.getVenueId() + "/staff";
        assertThat(post(path, admin, Map.of("email", "nobody@example.test")).status()).isEqualTo(404);
        assertThat(post(path, admin, Map.of("email", staff.email())).status()).isEqualTo(204);
        assertThat(get("/api/gate/events", staff).body()).hasSize(1);
        assertThat(call(HttpMethod.DELETE, path + "/" + staff.id(), admin, null).status()).isEqualTo(204);
        assertThat(get("/api/gate/events", staff).body()).isEmpty();
    }
}
