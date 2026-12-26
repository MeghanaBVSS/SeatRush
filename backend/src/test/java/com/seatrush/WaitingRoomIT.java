package com.seatrush;

import static org.assertj.core.api.Assertions.assertThat;

import com.seatrush.events.Event;
import com.seatrush.waitingroom.WaitingRoomService;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

class WaitingRoomIT extends IntegrationTest {
    @Autowired
    WaitingRoomService room;

    @Test
    void reservationsNeedAValidAdmission() {
        Event e = event(true, 60_000, 100);
        Event otherEvent = event(true, 60_000, 100);
        Customer c = customer();
        Customer thief = customer();
        List<Long> seat = seats(e.getId()).subList(0, 1);
        assertThat(reserve(c, e.getId(), seat, key()).code()).isEqualTo("NOT_ADMITTED");
        assertThat(reserve(c, e.getId(), seat, key(), "X-Admission-Token", "made.up.token").code()).isEqualTo("NOT_ADMITTED");
        assertThat(reserve(c, e.getId(), seat, key(), "X-Admission-Token", c.token()).code()).isEqualTo("NOT_ADMITTED");

        String token = admitted(e, c);
        assertThat(reserve(thief, e.getId(), seat, key(), "X-Admission-Token", token).code()).as("stolen").isEqualTo("NOT_ADMITTED");
        assertThat(reserve(c, otherEvent.getId(), seats(otherEvent.getId()).subList(0, 1), key(), "X-Admission-Token", token).code())
                .as("other event").isEqualTo("NOT_ADMITTED");
        assertThat(reserve(c, e.getId(), seat, key(), "X-Admission-Token", token).status()).isEqualTo(201);
    }

    @Test
    void leavingRevokesTheToken() {
        Event e = event(true, 60_000, 100);
        Customer c = customer();
        String token = admitted(e, c);
        assertThat(call(HttpMethod.DELETE, "/api/queue/" + e.getId(), c, null).status()).isEqualTo(204);
        assertThat(reserve(c, e.getId(), seats(e.getId()).subList(0, 1), key(), "X-Admission-Token", token).code()).isEqualTo("NOT_ADMITTED");
    }

    @Test
    void customersAreAdmittedInArrivalOrderAndNeverAboveCapacity() {
        Event e = paused(60_000, 3);
        List<Customer> line = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            Customer c = customer();
            line.add(c);
            assertThat(post("/api/queue/" + e.getId(), c, null).body().get("position").asInt()).isEqualTo(i + 1);
        }
        resume(e);
        eventually("the first three are in", () -> state(e, line.get(2)).equals("ADMITTED"));
        assertThat(state(e, line.get(0))).isEqualTo("ADMITTED");
        assertThat(state(e, line.get(1))).isEqualTo("ADMITTED");
        for (int i = 0; i < 5; i++) {
            room.admit(e);
        }
        assertThat(room.stats(e).active()).isEqualTo(3);
        assertThat(get("/api/queue/" + e.getId(), line.get(3)).body().get("position").asInt()).isEqualTo(1);

        call(HttpMethod.DELETE, "/api/queue/" + e.getId(), line.get(0), null);
        keepAlive(e, line.subList(3, 8), () -> state(e, line.get(3)).equals("ADMITTED"));
        assertThat(state(e, line.get(4))).isEqualTo("WAITING");
        assertThat(room.stats(e).peakActive()).isEqualTo(3);
    }

    @Test
    void joiningAgainKeepsThePlaceAndCreatesNoDuplicate() throws Exception {
        Event e = paused(1, 1);
        Customer first = customer();
        Customer second = customer();
        List<Callable<Reply>> taps = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            taps.add(() -> post("/api/queue/" + e.getId(), first, null));
        }
        assertThat(together(taps)).allMatch(r -> r.body().get("position").asInt() == 1 && r.body().get("queueLength").asInt() == 1);
        assertThat(post("/api/queue/" + e.getId(), second, null).body().get("position").asInt()).isEqualTo(2);
        assertThat(post("/api/queue/" + e.getId(), first, null).body().get("position").asInt()).isEqualTo(1);
    }

    @Test
    void admissionRateIsRespectedByConcurrentWorkers() throws Exception {
        long start = System.currentTimeMillis();
        Event e = event(true, 60, 1_000); // one per second
        for (int i = 0; i < 20; i++) {
            post("/api/queue/" + e.getId(), customer(), null);
        }
        List<Callable<Long>> workers = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            workers.add(() -> room.admit(e)); // compete with each other and with the scheduled job
        }
        together(workers);
        eventually("someone is admitted", () -> room.stats(e).admittedTotal() > 0);
        long admitted = room.stats(e).admittedTotal();
        long seconds = (System.currentTimeMillis() - start) / 1_000 + 1;
        assertThat(admitted).isBetween(1L, 1 + seconds);
    }

    @Test
    void silentCustomersLoseTheirPlaceAndTheirSession() {
        Event e = event(true, 60_000, 1);
        Customer gone = customer();
        Customer here = customer();
        post("/api/queue/" + e.getId(), gone, null);
        post("/api/queue/" + e.getId(), here, null);
        // "gone" is admitted but never polls again, so the short claim window ends and "here" gets in
        keepAlive(e, List.of(here), () -> state(e, here).equals("ADMITTED"));
        assertThat(state(e, gone)).isEqualTo("NOT_JOINED");
    }

    @Test
    void purchaseFreesTheSessionAndSoldOutEndsTheQueue() {
        Event e = event(true, 60_000, 1);
        Customer c = customer();
        String token = admitted(e, c);
        List<Long> s = seats(e.getId());
        jdbc.sql("UPDATE event_seats SET status = 'BLOCKED' WHERE event_id = ? AND id > ?").params(e.getId(), s.get(1)).update();
        String reservation = reserve(c, e.getId(), s.subList(0, 2), key(), "X-Admission-Token", token).text("id");
        assertThat(pay(c, startPayment(c, reservation).text("id"), "APPROVE").text("status")).isEqualTo("SUCCEEDED");
        assertThat(room.stats(e).active()).isZero();
        eventually("newcomers hear it is sold out", () -> post("/api/queue/" + e.getId(), customer(), null).text("state").equals("SOLD_OUT"));
    }

    private String admitted(Event e, Customer c) {
        post("/api/queue/" + e.getId(), c, null);
        eventually("admitted", () -> state(e, c).equals("ADMITTED"));
        return get("/api/queue/" + e.getId(), c).text("admissionToken");
    }

    private String state(Event e, Customer c) {
        return get("/api/queue/" + e.getId(), c).text("state");
    }

    private void keepAlive(Event e, List<Customer> line, java.util.function.BooleanSupplier until) {
        eventually("the next customer is admitted", () -> {
            line.forEach(c -> state(e, c));
            return until.getAsBoolean();
        });
    }

    /** Placeholder sessions fill the room, so tests can line people up before anyone is admitted. */
    private Event paused(int rate, int capacity) {
        Event e = event(true, rate, capacity);
        for (int i = 0; i < capacity; i++) {
            redis.opsForZSet().add(active(e), "placeholder-" + i, System.currentTimeMillis() + 3_600_000);
        }
        return e;
    }

    private void resume(Event e) {
        for (int i = 0; i < e.getMaxActiveSessions(); i++) {
            redis.opsForZSet().remove(active(e), "placeholder-" + i);
        }
    }

    private static String active(Event e) {
        return "wr:{" + e.getId() + "}:active";
    }
}
