package com.seatrush.payments;

import com.seatrush.bookings.Booking;
import com.seatrush.bookings.BookingService;
import com.seatrush.common.TxRunner;
import com.seatrush.messaging.Outbox;
import com.seatrush.messaging.Topics;
import com.seatrush.payments.PaymentProvider.Outcome;
import com.seatrush.payments.PaymentProvider.Statement;
import com.seatrush.reservations.Reservation;
import com.seatrush.reservations.ReservationService;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Applies provider statements to our books. Webhooks, retries and reconciliation all end here, so a payment has
 * the same effect once no matter how often or in which order the statements arrive.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SettlementService {
    public enum Result { APPLIED, DUPLICATE, IGNORED }

    private final PaymentRepository payments;
    private final ReservationService reservations;
    private final BookingService bookings;
    private final RefundService refunds;
    private final Outbox outbox;
    private final JdbcClient jdbc;
    private final TxRunner tx;
    private final MeterRegistry metrics;

    public Result apply(Statement s) {
        UUID reservationId = payments.reservationIdOf(s.paymentId()).orElse(null);
        if (reservationId == null) {
            log.warn("Statement {} refers to unknown payment {}", s.eventId(), s.paymentId());
            return Result.IGNORED;
        }
        Result result = tx.call(() -> {
            // Global lock order: reservation, payment, booking, seats.
            Reservation reservation = reservations.lockForSettlement(reservationId);
            Payment payment = payments.lock(s.paymentId()).orElseThrow();
            int first = jdbc.sql("""
                    INSERT INTO payment_events (provider, event_id, type, payment_id) VALUES (?, ?, ?, ?)
                    ON CONFLICT DO NOTHING""")
                    .params(s.provider(), s.eventId(), s.outcome().name(), s.paymentId()).update();
            if (first == 0) {
                return Result.DUPLICATE;
            }
            return settle(s, reservation, payment) ? Result.APPLIED : Result.IGNORED;
        });
        metrics.counter("seatrush.payment.statements", "outcome", s.outcome().name(), "result", result.name()).increment();
        return result;
    }

    private boolean settle(Statement s, Reservation reservation, Payment payment) {
        switch (s.outcome()) {
            case SUCCEEDED -> {
                return succeeded(s, reservation, payment);
            }
            case FAILED, CANCELLED -> {
                if (payment.getStatus() != Payment.Status.PENDING) {
                    return false;
                }
                boolean failed = s.outcome() == Outcome.FAILED;
                payment.moveTo(failed ? Payment.Status.FAILED : Payment.Status.CANCELLED, s.reason());
                if (failed) {
                    publish("PaymentFailed", reservation, payment, Map.of("reason", String.valueOf(s.reason())));
                }
                return true;
            }
            case ATTEMPT_FAILED -> { // the customer may try another card on the same payment
                if (payment.getStatus() != Payment.Status.PENDING) {
                    return false;
                }
                payment.noteFailedAttempt(s.reason());
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    private boolean succeeded(Statement s, Reservation reservation, Payment payment) {
        if (payment.moneyReceived()) {
            return false;
        }
        if (payment.getProviderRef() == null) {
            payment.linkProvider(s.ref());
        }
        String problem = null;
        if (s.amountCents() != payment.getAmountCents()) {
            problem = "Amount received does not match the order";
        } else if (payment.getStatus() != Payment.Status.PENDING) {
            problem = "Payment arrived after it was closed";
        } else if (!reservation.isActive()) {
            problem = "Payment arrived after the hold ended";
        }
        if (problem == null) {
            // An active reservation still owns its seats, even in the second before the expiry job reaches it.
            payment.moveTo(Payment.Status.SUCCEEDED, null);
            payments.saveAndFlush(payment);
            Booking booking = bookings.confirm(reservation);
            publish("PaymentCompleted", reservation, payment, Map.of("bookingId", booking.getId(), "reference", booking.getReference()));
        } else {
            // Compensation: the money is real but the seats are gone, so give it back.
            log.warn("Compensating payment {}: {}", payment.getId(), problem);
            payment.moveTo(Payment.Status.REFUND_PENDING, problem);
            payments.saveAndFlush(payment);
            refunds.create(payment, null, s.amountCents(), problem);
            publish("PaymentCompensated", reservation, payment, Map.of("reason", problem));
        }
        return true;
    }

    private void publish(String type, Reservation r, Payment p, Map<String, Object> extra) {
        Map<String, Object> data = new HashMap<>(Map.of("paymentId", p.getId(), "reservationId", p.getReservationId(),
                "eventId", r.getEventId(), "userId", p.getUserId(), "amountCents", p.getAmountCents(), "provider", p.getProvider()));
        data.putAll(extra);
        outbox.append(Topics.PAYMENTS, p.getId().toString(), type, data);
    }
}
