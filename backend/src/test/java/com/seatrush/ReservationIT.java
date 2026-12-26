package com.seatrush;

import static org.assertj.core.api.Assertions.assertThat;

import com.seatrush.events.Event;
import com.seatrush.inventory.HoldReconciler;
import com.seatrush.reservations.ReservationService;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

class ReservationIT extends IntegrationTest {
    @Autowired
    ReservationService reservations;
    @Autowired
    HoldReconciler reconciler;

    @Test
    void onlyOneOfManySimultaneousCustomersGetsTheSeat() throws Exception {
        Event e = event();
        long seat = seats(e.getId()).getFirst();
        List<Callable<Reply>> rush = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            Customer c = customer();
            rush.add(() -> reserve(c, e.getId(), List.of(seat), key()));
        }
        List<Reply> replies = together(rush);
        assertThat(replies).filteredOn(r -> r.status() == 201).hasSize(1);
        assertThat(replies).filteredOn(r -> r.status() != 201).allMatch(r -> r.status() == 409 && r.code().equals("SEATS_UNAVAILABLE"));
        assertThat(seatStatus(seat)).isEqualTo("HELD");
    }

    @Test
    void databaseAloneStillPreventsDoubleHoldsWhenRedisClaimsAreLost() throws Exception {
        Event e = event();
        long seat = seats(e.getId()).getFirst();
        List<Callable<Reply>> rush = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            Customer c = customer();
            rush.add(() -> {
                redis.delete("hold:{" + e.getId() + "}:" + seat); // Redis forgets the claim before each attempt
                return reserve(c, e.getId(), List.of(seat), key());
            });
        }
        assertThat(together(rush)).filteredOn(r -> r.status() == 201).hasSize(1);
        assertThat(count("FROM reservations WHERE event_id = ? AND status = 'ACTIVE'", e.getId())).isEqualTo(1);
    }

    @Test
    void multiSeatRequestTakesAllSeatsOrNone() {
        Event e = event();
        List<Long> s = seats(e.getId());
        assertThat(reserve(customer(), e.getId(), List.of(s.get(2)), key()).status()).isEqualTo(201);
        redis.delete("hold:{" + e.getId() + "}:" + s.get(2)); // make PostgreSQL, not Redis, find the conflict
        Reply r = reserve(customer(), e.getId(), List.of(s.get(0), s.get(1), s.get(2)), key());
        assertThat(r.status()).isEqualTo(409);
        assertThat(seatStatus(s.get(0))).isEqualTo("AVAILABLE");
        assertThat(seatStatus(s.get(1))).isEqualTo("AVAILABLE");
        // the loser's Redis claims were rolled back as well
        assertThat(reserve(customer(), e.getId(), List.of(s.get(0), s.get(1)), key()).status()).isEqualTo(201);
    }

    @Test
    void overlappingRequestsInOppositeOrderNeverDeadlockOrSplit() throws Exception {
        Event e = event();
        List<Long> s = seats(e.getId()).subList(0, 6);
        List<Callable<Reply>> rush = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            Customer c = customer();
            List<Long> pick = i % 2 == 0 ? List.of(s.get(i % 5), s.get(i % 5 + 1)) : List.of(s.get(i % 5 + 1), s.get(i % 5));
            rush.add(() -> reserve(c, e.getId(), pick, key()));
        }
        assertThat(together(rush)).allMatch(r -> r.status() == 201 || r.status() == 409);
        assertThat(count("FROM event_seats WHERE event_id = ? AND status = 'HELD'", e.getId()))
                .isEqualTo(2 * count("FROM reservations WHERE event_id = ? AND status = 'ACTIVE'", e.getId()));
    }

    @Test
    void repeatedRequestReturnsTheSameReservation() throws Exception {
        Event e = event();
        Customer c = customer();
        List<Long> s = seats(e.getId()).subList(0, 2);
        String key = key();
        List<Callable<Reply>> twins = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            twins.add(() -> reserve(c, e.getId(), s, key));
        }
        List<Reply> first = together(twins);
        // a twin that arrives mid-flight may be told the seats are taken, but it never creates a second hold
        assertThat(first).allMatch(r -> r.status() == 201 || r.status() == 409);
        Reply again = reserve(c, e.getId(), s, key);
        assertThat(again.status()).isEqualTo(201);
        assertThat(first).filteredOn(r -> r.status() == 201).isNotEmpty().allMatch(r -> r.text("id").equals(again.text("id")));
        assertThat(count("FROM reservations WHERE user_id = ?", c.id())).isEqualTo(1);
        assertThat(reserve(c, e.getId(), seats(e.getId()).subList(5, 6), key).code()).isEqualTo("IDEMPOTENCY_MISMATCH");
    }

    @Test
    void customerCannotHoldTwiceForOneEventOrExceedTheLimit() {
        Event e = event();
        Customer c = customer();
        List<Long> s = seats(e.getId());
        assertThat(reserve(c, e.getId(), s.subList(0, 7), key()).code()).isEqualTo("SEAT_LIMIT");
        assertThat(reserve(c, e.getId(), s.subList(0, 1), key()).status()).isEqualTo(201);
        assertThat(reserve(c, e.getId(), s.subList(1, 2), key()).code()).isEqualTo("ACTIVE_RESERVATION");
        assertThat(seatStatus(s.get(1))).isEqualTo("AVAILABLE");
    }

    @Test
    void seatsOfAnotherEventAreRejected() {
        Event a = event();
        Event b = event();
        assertThat(reserve(customer(), a.getId(), seats(b.getId()).subList(0, 1), key()).code()).isEqualTo("UNKNOWN_SEAT");
    }

    @Test
    void anotherCustomerCanNeitherSeeNorReleaseAReservation() {
        Event e = event();
        Customer owner = customer();
        Customer other = customer();
        long seat = seats(e.getId()).getFirst();
        String id = reserve(owner, e.getId(), List.of(seat), key()).text("id");
        assertThat(get("/api/reservations/" + id, other).status()).isEqualTo(404);
        assertThat(call(HttpMethod.DELETE, "/api/reservations/" + id, other, null).status()).isEqualTo(404);
        assertThat(startPayment(other, id).status()).isEqualTo(404);
        assertThat(seatStatus(seat)).isEqualTo("HELD");
        assertThat(call(HttpMethod.DELETE, "/api/reservations/" + id, owner, null).status()).isEqualTo(204);
        assertThat(call(HttpMethod.DELETE, "/api/reservations/" + id, owner, null).status()).isEqualTo(204);
        assertThat(seatStatus(seat)).isEqualTo("AVAILABLE");
        assertThat(reserve(other, e.getId(), List.of(seat), key()).status()).isEqualTo(201);
    }

    @Test
    void expiredHoldFreesTheSeatsAndNotifiesTheCustomer() {
        Event e = event();
        Customer c = customer();
        long seat = seats(e.getId()).getFirst();
        Reply r = reserve(c, e.getId(), List.of(seat), key());
        assertThat(r.body().get("remainingMs").asLong()).isBetween(290_000L, 300_000L);
        lapse(r.text("id"));
        eventually("the seat is free", () -> seatStatus(seat).equals("AVAILABLE"));
        assertThat(get("/api/reservations/" + r.text("id"), c).text("status")).isEqualTo("EXPIRED");
        assertThat(startPayment(c, r.text("id")).code()).isEqualTo("RESERVATION_EXPIRED");
        assertThat(reserve(customer(), e.getId(), List.of(seat), key()).status()).isEqualTo(201);
        eventually("the customer is notified", () -> count("FROM notifications WHERE user_id = ?", c.id()) == 1);
    }

    @Test
    void concurrentExpiryWorkersReleaseEachReservationOnce() throws Exception {
        Event e = event();
        List<Long> s = seats(e.getId());
        for (int i = 0; i < 20; i++) {
            lapse(reserve(customer(), e.getId(), List.of(s.get(i)), key()).text("id"));
        }
        together(List.<Callable<Integer>>of(reservations::expireDue, reservations::expireDue, reservations::expireDue));
        eventually("all are expired", () -> count("FROM reservations WHERE event_id = ? AND status = 'EXPIRED'", e.getId()) == 20);
        assertThat(count("FROM outbox_events WHERE type = 'ReservationExpired' AND payload->'data'->>'eventId' = ?", e.getId().toString())).isEqualTo(20);
    }

    @Test
    void reconciliationRemovesOrphanClaimsAndRestoresLostOnes() {
        Event e = event();
        List<Long> s = seats(e.getId());
        String real = reserve(customer(), e.getId(), List.of(s.get(0)), key()).text("id");
        String held = "hold:{" + e.getId() + "}:" + s.get(0);
        String orphan = "hold:{" + e.getId() + "}:" + s.get(1);
        redis.delete(held);
        redis.opsForValue().set(orphan, UUID.randomUUID().toString(), Duration.ofMinutes(2));
        assertThat(reserve(customer(), e.getId(), List.of(s.get(1)), key()).status()).isEqualTo(409);

        HoldReconciler.Result result = reconciler.reconcile(Duration.ofSeconds(20));

        assertThat(result.orphansRemoved()).isPositive();
        assertThat(result.claimsRestored()).isPositive();
        assertThat(redis.opsForValue().get(held)).isEqualTo(real);
        assertThat(reserve(customer(), e.getId(), List.of(s.get(1)), key()).status()).isEqualTo(201);
    }

    @Test
    void failedTransactionLeavesNoTrace() {
        Event e = event();
        Customer c = customer();
        long seat = seats(e.getId()).getFirst();
        // A trigger makes the last write of the hold fail, after the reservation rows were written.
        jdbc.sql("CREATE OR REPLACE FUNCTION test_boom() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN RAISE EXCEPTION ''boom''; END'").update();
        jdbc.sql("CREATE TRIGGER test_boom BEFORE UPDATE ON event_seats FOR EACH ROW WHEN (OLD.id = " + seat + ") EXECUTE FUNCTION test_boom()").update();
        try {
            assertThat(reserve(c, e.getId(), List.of(seat), key()).status()).isEqualTo(500);
        } finally {
            jdbc.sql("DROP TRIGGER test_boom ON event_seats").update();
        }
        assertThat(count("FROM reservations WHERE user_id = ?", c.id())).isZero();
        assertThat(seatStatus(seat)).isEqualTo("AVAILABLE");
        assertThat(reserve(c, e.getId(), List.of(seat), key()).status()).isEqualTo(201);
    }
}
