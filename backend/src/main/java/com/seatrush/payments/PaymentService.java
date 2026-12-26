package com.seatrush.payments;

import com.seatrush.common.ApiException;
import com.seatrush.common.SeatRushProperties;
import com.seatrush.common.TxRunner;
import com.seatrush.payments.PaymentProvider.Intent;
import com.seatrush.payments.PaymentProvider.Outcome;
import com.seatrush.payments.PaymentProvider.Statement;
import com.seatrush.reservations.Reservation;
import com.seatrush.reservations.ReservationService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService {
    public record Started(UUID id, String provider, String status, int amountCents, String currency, String clientSecret) {}

    public record View(UUID id, UUID reservationId, String status, int amountCents, String failureReason, UUID bookingId,
                       String bookingReference, String refundStatus) {}

    private record Stale(UUID id, String providerRef, boolean reservationOpen) {}

    private final PaymentRepository payments;
    private final ReservationService reservations;
    private final PaymentProvider provider;
    private final SettlementService settlement;
    private final JdbcClient jdbc;
    private final TxRunner tx;
    private final SeatRushProperties props;

    /** Repeating the call, with the same key or a new one, never opens a second payment for one reservation. */
    public Started start(UUID userId, UUID reservationId, String idempotencyKey) {
        Payment payment;
        try {
            payment = tx.call(() -> open(userId, reservationId, idempotencyKey));
        } catch (DataIntegrityViolationException e) {
            payment = tx.call(() -> open(userId, reservationId, idempotencyKey)); // the concurrent twin has committed
        }
        if (payment.getStatus() != Payment.Status.PENDING) {
            return started(payment, null);
        }
        // Network call, outside any transaction. The payment id is the provider's idempotency key.
        Intent intent = provider.createIntent(payment.getId(), payment.getAmountCents(), payment.getCurrency(),
                "SeatRush reservation " + reservationId);
        UUID id = payment.getId();
        tx.run(() -> {
            Payment p = payments.lock(id).orElseThrow();
            if (p.getProviderRef() == null) {
                p.linkProvider(intent.ref());
            }
        });
        return started(payment, intent.clientSecret());
    }

    private Payment open(UUID userId, UUID reservationId, String key) {
        Optional<Payment> replay = payments.findByUserIdAndIdempotencyKey(userId, key);
        if (replay.isPresent()) {
            if (!replay.get().getReservationId().equals(reservationId)) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "IDEMPOTENCY_MISMATCH",
                        "This idempotency key was already used for a different payment");
            }
            return replay.get();
        }
        Reservation r = reservations.lockPayable(userId, reservationId);
        Optional<Payment> open = payments.findByReservationIdAndStatus(reservationId, Payment.Status.PENDING);
        if (open.isPresent()) {
            return open.get();
        }
        Instant now = Instant.now();
        return payments.saveAndFlush(new Payment(UUID.randomUUID(), reservationId, userId, provider.name(), null, key,
                r.getTotalCents(), "usd", Payment.Status.PENDING, null, now, now));
    }

    public View get(UUID userId, UUID paymentId) {
        return jdbc.sql("""
                SELECT p.id, p.reservation_id, p.status, p.amount_cents, p.failure_reason, b.id AS booking_id,
                       b.reference AS booking_reference, r.status AS refund_status
                FROM payments p
                LEFT JOIN bookings b ON b.reservation_id = p.reservation_id AND p.status = 'SUCCEEDED'
                LEFT JOIN refunds r ON r.payment_id = p.id
                WHERE p.id = ? AND p.user_id = ?""").params(paymentId, userId).query(View.class).optional()
                .orElseThrow(() -> ApiException.notFound("Payment"));
    }

    @Scheduled(fixedDelay = 15_000, initialDelay = 20_000)
    void reconcileScheduled() {
        reconcile(props.payments().reconcileAfter().toSeconds());
    }

    /**
     * Closes payments whose webhook never came. For an open reservation it asks the provider for the truth; for a
     * closed one it cancels the payment, and settles it with a refund if the customer had already been charged.
     */
    public int reconcile(long olderThanSeconds) {
        List<Stale> stale = jdbc.sql("""
                SELECT p.id, p.provider_ref, (r.status = 'ACTIVE') AS reservation_open
                FROM payments p JOIN reservations r ON r.id = p.reservation_id
                WHERE p.status = 'PENDING' AND p.provider = :provider
                  AND (p.created_at <= now() - make_interval(secs => :age) OR r.status <> 'ACTIVE')
                ORDER BY p.created_at LIMIT 100""")
                .param("provider", provider.name()).param("age", olderThanSeconds).query(Stale.class).list();
        int settled = 0;
        for (Stale p : stale) {
            try {
                if (p.providerRef() == null) {
                    // The provider call never completed. Cancel only once nobody can still be waiting on it.
                    if (!p.reservationOpen()) {
                        settlement.apply(new Statement(provider.name(), "reconcile:" + p.id() + ":unlinked", Outcome.CANCELLED,
                                p.id(), null, 0, "Payment was never started"));
                        settled++;
                    }
                    continue;
                }
                Statement truth = p.reservationOpen() ? provider.fetch(p.id(), p.providerRef()) : provider.cancel(p.id(), p.providerRef());
                if (truth.outcome() != Outcome.OPEN && settlement.apply(truth) == SettlementService.Result.APPLIED) {
                    settled++;
                }
            } catch (RuntimeException e) {
                log.warn("Payment {} could not be reconciled, will retry: {}", p.id(), e.toString());
            }
        }
        return settled;
    }

    private static Started started(Payment p, String secret) {
        return new Started(p.getId(), p.getProvider(), p.getStatus().name(), p.getAmountCents(), p.getCurrency(), secret);
    }
}
