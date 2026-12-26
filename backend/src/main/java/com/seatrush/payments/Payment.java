package com.seatrush.payments;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "payments")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PACKAGE)
public class Payment {
    /** SUCCEEDED means the money was applied to a booking. Money that cannot be applied goes to REFUND_PENDING. */
    public enum Status { PENDING, SUCCEEDED, FAILED, CANCELLED, REFUND_PENDING, REFUNDED }

    private static final Map<Status, Set<Status>> ALLOWED = Map.of(
            Status.PENDING, EnumSet.of(Status.SUCCEEDED, Status.FAILED, Status.CANCELLED, Status.REFUND_PENDING),
            Status.FAILED, EnumSet.of(Status.REFUND_PENDING),
            Status.CANCELLED, EnumSet.of(Status.REFUND_PENDING),
            Status.SUCCEEDED, EnumSet.of(Status.REFUND_PENDING),
            Status.REFUND_PENDING, EnumSet.of(Status.REFUNDED),
            Status.REFUNDED, EnumSet.noneOf(Status.class));

    @Id
    private UUID id;
    private UUID reservationId;
    private UUID userId;
    private String provider;
    private String providerRef;
    private String idempotencyKey;
    private int amountCents;
    private String currency;
    @Enumerated(EnumType.STRING)
    private Status status;
    private String failureReason;
    private Instant createdAt;
    private Instant updatedAt;

    void moveTo(Status next, String reason) {
        if (!ALLOWED.get(status).contains(next)) {
            throw new IllegalStateException("Payment " + id + " cannot go from " + status + " to " + next);
        }
        status = next;
        failureReason = reason;
        updatedAt = Instant.now();
    }

    void linkProvider(String ref) {
        providerRef = ref;
        updatedAt = Instant.now();
    }

    void noteFailedAttempt(String reason) {
        failureReason = reason;
        updatedAt = Instant.now();
    }

    boolean moneyReceived() {
        return status == Status.SUCCEEDED || status == Status.REFUND_PENDING || status == Status.REFUNDED;
    }
}
