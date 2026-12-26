package com.seatrush.reservations;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "reservations")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PACKAGE)
public class Reservation {
    public enum Status { ACTIVE, CONFIRMED, EXPIRED, CANCELLED }

    @Id
    private UUID id;
    private UUID eventId;
    private UUID userId;
    @Enumerated(EnumType.STRING)
    private Status status;
    private int totalCents;
    private String idempotencyKey;
    private Instant createdAt;
    private Instant expiresAt;
    private Instant closedAt;

    public boolean isActive() {
        return status == Status.ACTIVE;
    }

    /** ACTIVE is the only state that can change, and it changes once. */
    void close(Status outcome) {
        if (status != Status.ACTIVE || outcome == Status.ACTIVE) {
            throw new IllegalStateException("Reservation " + id + " cannot go from " + status + " to " + outcome);
        }
        status = outcome;
        closedAt = Instant.now();
    }
}
