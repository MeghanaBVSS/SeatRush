package com.seatrush;

import static org.assertj.core.api.Assertions.assertThat;

import com.seatrush.events.Event;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.stream.IntStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

class TicketIT extends IntegrationTest {
    private JsonNode ticket(Customer c, String booking) {
        return get("/api/bookings/" + booking, c).body().get("tickets").get(0);
    }

    private Reply check(String code) {
        return post("/api/tickets/check", null, Map.of("code", code));
    }

    private Reply scan(Customer staff, UUID event, String code, String key) {
        return post("/api/gate/scan", staff, Map.of("eventId", event, "code", code, "key", key));
    }

    private void openDoors(Event e) {
        jdbc.sql("UPDATE events SET doors_at = now(), starts_at = now() + interval '1 hour' WHERE id = ?").param(e.getId()).update();
    }

    private Customer staffAt(Event e) {
        Customer staff = customer();
        jdbc.sql("INSERT INTO venue_staff (venue_id, user_id) VALUES (?, ?)").params(e.getVenueId(), staff.id()).update();
        return staff;
    }

    private String transfer(Customer from, String ticket, Customer to) {
        Reply offer = post("/api/tickets/" + ticket + "/transfer", from, Map.of("email", to.email().toUpperCase()));
        assertThat(offer.status()).isEqualTo(201);
        return offer.text("token");
    }

    @Test
    void anybodyWhoScansTheQrSeesTheTicketButNoPersonalData() {
        Customer c = customer();
        Event e = event();
        String code = ticket(c, book(c, e.getId(), seats(e.getId()).subList(0, 1))).get("code").asString();

        Reply plain = check(code);
        Reply link = check("https://tickets.example/t#" + code);

        assertThat(plain.text("state")).isEqualTo("VALID");
        assertThat(plain.text("eventTitle")).isEqualTo("Test Event");
        assertThat(link.body()).isEqualTo(plain.body());
        assertThat(plain.body().toString()).doesNotContain("Test Person", c.email(), "reference", "price");
        assertThat(check(code.substring(0, code.length() - 1) + (code.endsWith("0") ? "1" : "0")).text("state")).isEqualTo("INVALID");
        assertThat(check("hello").text("state")).isEqualTo("INVALID");
    }

    @Test
    void aTransferMovesTheTicketAndVoidsTheOldCode() {
        Customer buyer = customer();
        Customer friend = customer();
        Customer stranger = customer();
        Event e = event();
        String booking = book(buyer, e.getId(), seats(e.getId()).subList(0, 2));
        JsonNode before = ticket(buyer, booking);
        String id = before.get("id").asString();

        assertThat(post("/api/tickets/" + id + "/transfer", stranger, Map.of("email", friend.email())).status()).isEqualTo(404);
        assertThat(post("/api/tickets/" + id + "/transfer", buyer, Map.of("email", buyer.email())).code()).isEqualTo("OWN_ADDRESS");
        String token = transfer(buyer, id, friend);
        assertThat(jdbc.sql("SELECT count(*) FROM ticket_transfers WHERE token_hash = ?").param(token).query(Integer.class).single()).isZero();

        assertThat(post("/api/transfers/accept", stranger, Map.of("token", token)).code()).isEqualTo("WRONG_ACCOUNT");
        assertThat(post("/api/transfers/preview", friend, Map.of("token", token)).text("fromName")).isEqualTo("Test Person");
        assertThat(post("/api/transfers/accept", friend, Map.of("token", token)).status()).isEqualTo(200);
        assertThat(post("/api/transfers/accept", friend, Map.of("token", token)).code()).isEqualTo("TRANSFER_CLOSED");

        assertThat(check(before.get("code").asString()).text("state")).isEqualTo("REPLACED");
        JsonNode after = get("/api/bookings/" + booking, buyer).body().get("tickets").valueStream()
                .filter(t -> t.get("id").asString().equals(id)).findFirst().orElseThrow();
        assertThat(after.get("state").asString()).isEqualTo("TRANSFERRED");
        assertThat(after.path("code").isNull() || after.path("code").isMissingNode()).isTrue();

        JsonNode mine = get("/api/tickets/received", friend).body();
        assertThat(mine).hasSize(1);
        JsonNode ticket = mine.get(0).get("ticket");
        assertThat(ticket.path("priceCents").isNull() || ticket.path("priceCents").isMissingNode()).isTrue();
        assertThat(check(ticket.get("code").asString()).text("state")).isEqualTo("VALID");
        assertThat(get("/api/tickets/" + id, buyer).status()).isEqualTo(404);
        assertThat(post("/api/bookings/" + booking + "/cancel", buyer, null).code()).isEqualTo("TICKETS_IN_USE");
        assertBooksBalance(e.getId());
    }

    @Test
    void aWithdrawnOrReplacedLinkIsDead() {
        Customer buyer = customer();
        Customer friend = customer();
        Event e = event();
        String id = ticket(buyer, book(buyer, e.getId(), seats(e.getId()).subList(0, 1))).get("id").asString();

        String first = transfer(buyer, id, friend);
        String second = transfer(buyer, id, friend);
        assertThat(post("/api/transfers/accept", friend, Map.of("token", first)).status()).isEqualTo(410);
        assertThat(call(HttpMethod.DELETE, "/api/tickets/" + id + "/transfer", buyer, null).status()).isEqualTo(204);
        assertThat(post("/api/transfers/accept", friend, Map.of("token", second)).status()).isEqualTo(410);
        assertThat(get("/api/tickets/" + id, buyer).status()).isEqualTo(200);
    }

    @Test
    void twentyScannersAdmitOneGuest() throws Exception {
        Customer c = customer();
        Event e = event();
        String code = ticket(c, book(c, e.getId(), seats(e.getId()).subList(0, 1))).get("code").asString();
        Customer staff = staffAt(e);
        assertThat(scan(staff, e.getId(), code, key()).text("result")).isEqualTo("NOT_OPEN");
        openDoors(e);

        List<Callable<String>> scans = IntStream.range(0, 20).<Callable<String>>mapToObj(i -> () -> scan(staff, e.getId(), code, key()).text("result")).toList();
        List<String> results = together(scans);

        assertThat(results).containsOnlyOnce("ADMITTED").filteredOn("ALREADY_USED"::equals).hasSize(19);
        assertThat(check(code).text("state")).isEqualTo("USED");
        assertThat(count("FROM ticket_scans WHERE event_id = ?", e.getId())).isEqualTo(21);
        assertThat(get("/api/gate/events/" + e.getId() + "/log", staff).body()).hasSize(21);
    }

    @Test
    void aRepeatedScanRequestIsNotASecondEntry() {
        Customer c = customer();
        Event e = event();
        String code = ticket(c, book(c, e.getId(), seats(e.getId()).subList(0, 1))).get("code").asString();
        Customer staff = staffAt(e);
        openDoors(e);
        String key = key();

        assertThat(scan(staff, e.getId(), code, key).text("result")).isEqualTo("ADMITTED");
        Reply again = scan(staff, e.getId(), code, key);
        assertThat(again.text("result")).isEqualTo("ADMITTED");
        assertThat(again.body().get("admitted").asInt()).isEqualTo(1);
        assertThat(scan(staff, e.getId(), code, key()).text("result")).isEqualTo("ALREADY_USED");
    }

    @Test
    void theGateRefusesOtherEventsCancelledTicketsAndPeopleWithoutAnAssignment() {
        Customer c = customer();
        Event e = event();
        Event other = event();
        String booking = book(c, e.getId(), seats(e.getId()).subList(0, 1));
        String code = ticket(c, booking).get("code").asString();
        Customer staff = staffAt(e);
        Customer elsewhere = staffAt(other);

        assertThat(scan(elsewhere, e.getId(), code, key()).status()).isEqualTo(404);
        assertThat(scan(c, e.getId(), code, key()).status()).isEqualTo(404);
        assertThat(scan(null, e.getId(), code, key()).status()).isEqualTo(401);
        assertThat(scan(elsewhere, other.getId(), code, key()).text("result")).isEqualTo("WRONG_EVENT");
        assertThat(scan(staff, e.getId(), "nonsense", key()).text("result")).isEqualTo("INVALID");
        assertThat(post("/api/bookings/" + booking + "/cancel", c, null).status()).isEqualTo(200);
        assertThat(scan(staff, e.getId(), code, key()).text("result")).isEqualTo("CANCELLED");
        assertThat(get("/api/gate/events", staff).body()).hasSize(1);
        assertThat(get("/api/gate/events", c).body()).isEmpty();
        assertThat(get("/api/auth/me", staff).body().get("gate").asBoolean()).isTrue();
    }

    @Test
    void ticketsDownloadAsAPdfWithOnePagePerSeat() throws Exception {
        Customer c = customer();
        Event e = event();
        jdbc.sql("UPDATE events SET title = 'Zażółć 東京 Night with a title long enough to need several lines' WHERE id = ?").param(e.getId()).update();
        String booking = book(c, e.getId(), seats(e.getId()).subList(0, 2));

        byte[] file = RestClient.builder().requestFactory(new JdkClientHttpRequestFactory()).build().get()
                .uri("http://localhost:" + port + "/api/bookings/" + booking + "/pdf").header("Authorization", "Bearer " + c.token())
                .retrieve().body(byte[].class);

        try (PDDocument pdf = Loader.loadPDF(file)) {
            assertThat(pdf.getNumberOfPages()).isEqualTo(2);
            assertThat(new PDFTextStripper().getText(pdf).replaceAll("\\s+", " ")).contains("Night with a title", "Doors", "Section");
        }
        assertThat(get("/api/bookings/" + booking + "/pdf", customer()).status()).isEqualTo(404);
    }
}
