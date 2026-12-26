package com.seatrush.payments;

import com.seatrush.bookings.BookingService;
import com.seatrush.bookings.RefundPort;
import com.seatrush.common.TxRunner;
import com.seatrush.messaging.Outbox;
import com.seatrush.messaging.Topics;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Refunds are recorded with the state change that caused them and executed afterwards, with retries. */
@Slf4j
@Service
public class RefundService implements RefundPort {
    private static final int MAX_ATTEMPTS = 10;

    record Due(UUID id, UUID paymentId, UUID bookingId, int amountCents, int attempts) {}

    private final PaymentRepository payments;
    private final BookingService bookings;
    private final PaymentProvider provider;
    private final Outbox outbox;
    private final JdbcClient jdbc;
    private final TxRunner tx;

    // Lazy breaks the constructor cycle: bookings only know the RefundPort interface.
    RefundService(PaymentRepository payments, @Lazy BookingService bookings, PaymentProvider provider, Outbox outbox,
                  JdbcClient jdbc, TxRunner tx) {
        this.payments = payments;
        this.bookings = bookings;
        this.provider = provider;
        this.outbox = outbox;
        this.jdbc = jdbc;
        this.tx = tx;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void requestRefund(UUID reservationId, UUID bookingId, String reason) {
        UUID paymentId = payments.findByReservationIdAndStatus(reservationId, Payment.Status.SUCCEEDED).orElseThrow().getId();
        Payment payment = payments.lock(paymentId).orElseThrow();
        payment.moveTo(Payment.Status.REFUND_PENDING, reason);
        payments.saveAndFlush(payment);
        create(payment, bookingId, payment.getAmountCents(), reason);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    void create(Payment payment, UUID bookingId, int amountCents, String reason) {
        jdbc.sql("""
                INSERT INTO refunds (id, payment_id, booking_id, amount_cents, reason, status, next_attempt_at, created_at)
                VALUES (?, ?, ?, ?, ?, 'PENDING', now(), now())""")
                .params(UUID.randomUUID(), payment.getId(), bookingId, amountCents, reason).update();
    }

    @Scheduled(fixedDelay = 2_000)
    public void processDue() {
        // Lease first, then call the provider without holding any lock.
        List<Due> due = tx.call(() -> jdbc.sql("""
                UPDATE refunds SET attempts = attempts + 1, next_attempt_at = now() + interval '60 seconds'
                WHERE id IN (SELECT id FROM refunds WHERE status = 'PENDING' AND next_attempt_at <= now()
                             ORDER BY next_attempt_at LIMIT 50 FOR UPDATE SKIP LOCKED)
                RETURNING id, payment_id, booking_id, amount_cents, attempts""").query(Due.class).list());
        due.forEach(this::execute);
    }

    private void execute(Due r) {
        try {
            Payment p = payments.findById(r.paymentId()).orElseThrow();
            if (!provider.name().equals(p.getProvider())) {
                throw new IllegalStateException("Payment was taken by provider " + p.getProvider());
            }
            String ref = provider.refund(p.getId(), p.getProviderRef(), r.amountCents());
            tx.run(() -> complete(r, ref));
        } catch (RuntimeException e) {
            boolean exhausted = r.attempts() >= MAX_ATTEMPTS;
            log.error("Refund {} attempt {} failed{}", r.id(), r.attempts(), exhausted ? ", needs an operator" : "", e);
            jdbc.sql("""
                    UPDATE refunds SET last_error = left(:error, 500), status = :status,
                        next_attempt_at = now() + make_interval(secs => least(3600, power(2, attempts) * 5))
                    WHERE id = :id AND status = 'PENDING'""")
                    .param("error", e.toString()).param("status", exhausted ? "FAILED" : "PENDING").param("id", r.id()).update();
        }
    }

    private void complete(Due r, String ref) {
        Payment p = payments.lock(r.paymentId()).orElseThrow();
        int updated = jdbc.sql("""
                UPDATE refunds SET status = 'COMPLETED', provider_ref = ?, completed_at = now(), last_error = NULL
                WHERE id = ? AND status = 'PENDING'""").params(ref, r.id()).update();
        if (updated == 0) {
            return;
        }
        p.moveTo(Payment.Status.REFUNDED, p.getFailureReason());
        payments.saveAndFlush(p);
        Map<String, Object> data = new HashMap<>(Map.of("paymentId", p.getId(), "userId", p.getUserId(), "amountCents", r.amountCents()));
        if (r.bookingId() != null) {
            bookings.markRefunded(r.bookingId());
            data.put("bookingId", r.bookingId());
        }
        outbox.append(Topics.PAYMENTS, p.getId().toString(), "RefundCompleted", data);
    }
}
