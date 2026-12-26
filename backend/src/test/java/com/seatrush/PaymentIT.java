package com.seatrush;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.seatrush.common.Hmac;
import com.seatrush.events.Event;
import com.seatrush.payments.PaymentService;
import com.seatrush.reservations.ReservationService;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

class PaymentIT extends IntegrationTest {
    @Autowired
    PaymentService payments;
    @Autowired
    ReservationService reservations;

    @Test
    void bookAndCancelEndToEnd() {
        Event e = event();
        Customer c = customer();
        List<Long> s = seats(e.getId()).subList(0, 3);
        String booking = book(c, e.getId(), s);
        assertThat(booking).isNotNull();

        Reply detail = get("/api/bookings/" + booking, c);
        assertThat(detail.body().at("/booking/status").asString()).isEqualTo("CONFIRMED");
        assertThat(detail.body().at("/booking/totalCents").asInt()).isEqualTo(15_000);
        assertThat(detail.body().get("tickets")).hasSize(3);
        assertThat(detail.body().at("/tickets/0/code").asString()).startsWith("SR1.");
        assertThat(get("/api/bookings/" + booking, customer()).status()).isEqualTo(404);
        assertThat(post("/api/bookings/" + booking + "/cancel", customer(), null).status()).isEqualTo(404);
        eventually("confirmation arrives", () -> count("FROM notifications WHERE user_id = ? AND title LIKE 'You''re going%'", c.id()) == 1);

        assertThat(post("/api/bookings/" + booking + "/cancel", c, null).body().at("/booking/status").asString()).isIn("CANCELLED", "REFUNDED");
        assertThat(post("/api/bookings/" + booking + "/cancel", c, null).status()).isEqualTo(200);
        eventually("refund completes", () -> get("/api/bookings/" + booking, c).body().at("/booking/status").asString().equals("REFUNDED"));
        assertThat(s).allMatch(id -> seatStatus(id).equals("AVAILABLE"));
        assertThat(count("FROM refunds WHERE booking_id = ?::uuid", booking)).isEqualTo(1);
        assertThat(get("/api/bookings/" + booking, c).body().at("/tickets/0").has("code")).isFalse();
        assertThat(book(customer(), e.getId(), s)).as("released seats can be sold again").isNotNull();
        assertBooksBalance(e.getId());
    }

    @Test
    void repeatedAndParallelPaymentRequestsChargeOnce() throws Exception {
        Event e = event();
        Customer c = customer();
        String reservation = reserve(c, e.getId(), seats(e.getId()).subList(0, 1), key()).text("id");
        List<Reply> starts = together(Collections.nCopies(10, () -> startPayment(c, reservation)));
        assertThat(starts).allMatch(r -> r.status() == 201);
        assertThat(starts.stream().map(r -> r.text("id")).distinct()).hasSize(1);
        String payment = starts.getFirst().text("id");

        List<Reply> pays = together(Collections.nCopies(10, () -> pay(c, payment, "APPROVE")));
        assertThat(pays).allMatch(r -> r.status() == 200);
        assertThat(count("FROM mock_provider_charges WHERE payment_id = ?::uuid AND status = 'SUCCEEDED'", payment)).isEqualTo(1);
        assertThat(count("FROM bookings WHERE reservation_id = ?::uuid", reservation)).isEqualTo(1);
        assertThat(count("FROM outbox_events WHERE type = 'BookingConfirmed' AND payload->'data'->>'userId' = ?", c.id().toString())).isEqualTo(1);
        assertBooksBalance(e.getId());
    }

    @Test
    void replayedWebhookHasNoSecondEffect() throws Exception {
        Event e = event();
        Customer c = customer();
        String reservation = reserve(c, e.getId(), seats(e.getId()).subList(0, 1), key()).text("id");
        String payment = startPayment(c, reservation).text("id");
        String body = webhook("evt_replay_" + payment, payment, "SUCCEEDED", 5_000);
        List<Reply> replies = together(Collections.nCopies(12, () -> deliver(body, sign(body))));
        assertThat(replies).allMatch(r -> r.status() == 200);
        assertThat(replies).filteredOn(r -> r.text("result").equals("APPLIED")).hasSize(1);
        // the same payment reported under a different event id is recognised too
        String other = webhook("evt_other_" + payment, payment, "SUCCEEDED", 5_000);
        assertThat(deliver(other, sign(other)).text("result")).isEqualTo("IGNORED");
        assertThat(count("FROM bookings WHERE reservation_id = ?::uuid", reservation)).isEqualTo(1);
    }

    @Test
    void forgedWebhookIsRejected() {
        Event e = event();
        Customer c = customer();
        String reservation = reserve(c, e.getId(), seats(e.getId()).subList(0, 1), key()).text("id");
        String payment = startPayment(c, reservation).text("id");
        String body = webhook("evt_forged", payment, "SUCCEEDED", 5_000);
        assertThat(deliver(body, "0".repeat(64)).code()).isEqualTo("BAD_SIGNATURE");
        assertThat(deliver(body.replace("evt_forged", "evt_forgee"), sign(body)).code()).isEqualTo("BAD_SIGNATURE");
        assertThat(post("/api/webhooks/mock", null, body).code()).isEqualTo("BAD_SIGNATURE");
        assertThat(get("/api/payments/" + payment, c).text("status")).isEqualTo("PENDING");
    }

    @Test
    void declinedPaymentKeepsTheHoldAndAllowsAnotherTry() {
        Event e = event();
        Customer c = customer();
        long seat = seats(e.getId()).getFirst();
        String reservation = reserve(c, e.getId(), List.of(seat), key()).text("id");
        Reply declined = pay(c, startPayment(c, reservation).text("id"), "DECLINE");
        assertThat(declined.text("status")).isEqualTo("FAILED");
        assertThat(declined.text("failureReason")).contains("declined");
        assertThat(seatStatus(seat)).isEqualTo("HELD");
        assertThat(pay(c, startPayment(c, reservation).text("id"), "APPROVE").text("status")).isEqualTo("SUCCEEDED");
        assertBooksBalance(e.getId());
    }

    @Test
    void paymentThatSucceedsAfterExpiryIsRefundedAndTheNewOwnerKeepsTheSeat() {
        Event e = event();
        Customer late = customer();
        Customer next = customer();
        long seat = seats(e.getId()).getFirst();
        String reservation = reserve(late, e.getId(), List.of(seat), key()).text("id");
        String payment = startPayment(late, reservation).text("id");
        assertThat(pay(late, payment, "DELAY").text("status")).isEqualTo("PENDING");
        lapse(reservation);
        eventually("the hold is released", () -> { reservations.expireDue(); return seatStatus(seat).equals("AVAILABLE"); });
        assertThat(book(next, e.getId(), List.of(seat))).isNotNull();

        eventually("the late payment is refunded", () -> get("/api/payments/" + payment, late).text("status").equals("REFUNDED"));
        assertThat(count("FROM bookings WHERE user_id = ?", late.id())).isZero();
        assertThat(count("FROM mock_provider_charges WHERE payment_id = ?::uuid AND refund_ref IS NOT NULL", payment)).isEqualTo(1);
        eventually("the customer is told", () -> count("FROM notifications WHERE user_id = ? AND title = 'Payment returned'", late.id()) == 1);
        assertBooksBalance(e.getId());
    }

    @Test
    void wrongAmountIsRefundedInsteadOfBooked() {
        Event e = event();
        Customer c = customer();
        String reservation = reserve(c, e.getId(), seats(e.getId()).subList(0, 1), key()).text("id");
        String payment = startPayment(c, reservation).text("id");
        String body = webhook("evt_short_" + payment, payment, "SUCCEEDED", 1);
        assertThat(deliver(body, sign(body)).text("result")).isEqualTo("APPLIED");
        assertThat(get("/api/payments/" + payment, c).text("status")).isIn("REFUND_PENDING", "REFUNDED");
        assertThat(count("FROM bookings WHERE user_id = ?", c.id())).isZero();
    }

    @Test
    void reconciliationFindsAPaymentWhoseWebhookWasLost() {
        Event e = event();
        Customer c = customer();
        String reservation = reserve(c, e.getId(), seats(e.getId()).subList(0, 1), key()).text("id");
        String payment = startPayment(c, reservation).text("id");
        // the provider took the money but its webhook never reached us
        jdbc.sql("UPDATE mock_provider_charges SET status = 'SUCCEEDED' WHERE payment_id = ?::uuid").param(payment).update();
        payments.reconcile(0);
        assertThat(get("/api/payments/" + payment, c).text("status")).isEqualTo("SUCCEEDED");
        assertThat(count("FROM bookings WHERE reservation_id = ?::uuid", reservation)).isEqualTo(1);
        payments.reconcile(0);
        assertBooksBalance(e.getId());
    }

    @Test
    void reconciliationCancelsPaymentsOfExpiredHolds() {
        Event e = event();
        Customer c = customer();
        String reservation = reserve(c, e.getId(), seats(e.getId()).subList(0, 1), key()).text("id");
        String payment = startPayment(c, reservation).text("id");
        lapse(reservation);
        eventually("the hold expires", () -> get("/api/reservations/" + reservation, c).text("status").equals("EXPIRED"));
        payments.reconcile(60);
        assertThat(get("/api/payments/" + payment, c).text("status")).isEqualTo("CANCELLED");
        // approving afterwards cannot take money, because the provider closed the charge
        assertThat(pay(c, payment, "APPROVE").text("status")).isEqualTo("CANCELLED");
    }

    @Test
    void settlementRacingExpiryEndsInExactlyOneOutcome() throws Exception {
        Event e = event();
        List<Long> s = seats(e.getId());
        List<Callable<Object>> race = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            Customer c = customer();
            String reservation = reserve(c, e.getId(), List.of(s.get(i)), key()).text("id");
            String payment = startPayment(c, reservation).text("id");
            lapse(reservation);
            race.add(() -> pay(c, payment, "APPROVE"));
            race.add(reservations::expireDue);
        }
        together(race);
        eventually("every payment is settled", () -> count("FROM payments p JOIN reservations r ON r.id = p.reservation_id WHERE r.event_id = ? AND p.status IN ('PENDING', 'REFUND_PENDING')", e.getId()) == 0);
        assertThat(count("FROM reservations r WHERE r.event_id = ? AND (r.status = 'CONFIRMED') <> EXISTS (SELECT 1 FROM bookings b WHERE b.reservation_id = r.id)", e.getId())).isZero();
        assertBooksBalance(e.getId());
    }

    @Test
    void aHundredSeatsSellExactlyOnceUnderARush() throws Exception {
        Event e = event();
        List<Long> s = seats(e.getId());
        assertThat(s).hasSize(100);
        List<Callable<Integer>> rush = new ArrayList<>();
        for (int i = 0; i < 250; i++) {
            Customer c = customer();
            int offset = i;
            rush.add(() -> {
                for (int n = 0; n < 100; n++) {
                    Reply r = reserve(c, e.getId(), List.of(s.get((offset + n) % 100)), key());
                    if (r.status() == 201) {
                        return pay(c, startPayment(c, r.text("id")).text("id"), "APPROVE").status();
                    }
                }
                return 409;
            });
        }
        assertThat(together(rush)).filteredOn(status -> status == 200).hasSize(100);
        assertThat(count("FROM event_seats WHERE event_id = ? AND status = 'BOOKED'", e.getId())).isEqualTo(100);
        assertThat(count("FROM bookings WHERE event_id = ? AND status = 'CONFIRMED'", e.getId())).isEqualTo(100);
        assertBooksBalance(e.getId());
    }

    @Test
    void databaseRejectsASecondSaleAndIllegalTransitions() {
        Event e = event();
        Customer c = customer();
        long seat = seats(e.getId()).getFirst();
        String booking = book(c, e.getId(), List.of(seat));
        assertThatThrownBy(() -> jdbc.sql("INSERT INTO booking_seats (id, booking_id, event_seat_id, price_cents) VALUES (?, ?::uuid, ?, 1)")
                .params(UUID.randomUUID(), booking, seat).update())
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("booking_seats_one_live_sale_uq");
        assertThatThrownBy(() -> jdbc.sql("UPDATE bookings SET status = 'REFUNDED', cancelled_at = now() WHERE id = ?::uuid").param(booking).update())
                .hasMessageContaining("illegal bookings transition");
        assertThatThrownBy(() -> jdbc.sql("UPDATE reservations SET status = 'ACTIVE' WHERE user_id = ?").param(c.id()).update())
                .hasMessageContaining("illegal reservations transition");
    }

    @Test
    void cancellingAnEventRefundsEveryBooking() {
        Event e = event();
        List<Long> s = seats(e.getId());
        for (int i = 0; i < 3; i++) {
            book(customer(), e.getId(), List.of(s.get(i)));
        }
        assertThat(post("/api/admin/events/" + e.getId() + "/status", administrator(), Map.of("status", "CANCELLED")).status()).isEqualTo(204);
        eventually("all bookings are refunded", () -> count("FROM bookings WHERE event_id = ? AND status = 'REFUNDED'", e.getId()) == 3);
        assertThat(reserve(customer(), e.getId(), List.of(s.get(5)), key()).code()).isEqualTo("NOT_ON_SALE");
        assertBooksBalance(e.getId());
    }

    private String webhook(String eventId, String paymentId, String status, int amount) {
        return json.writeValueAsString(Map.of("id", eventId, "status", status, "ref", "mock_" + paymentId.replace("-", ""),
                "paymentId", paymentId, "amount", amount));
    }

    private static String sign(String body) {
        return Hmac.sha256Hex(MOCK_SECRET, body);
    }

    private Reply deliver(String body, String signature) {
        return post("/api/webhooks/mock", null, body, "X-Mock-Signature", signature);
    }
}
