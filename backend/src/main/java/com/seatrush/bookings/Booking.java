package com.seatrush.bookings;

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
@Table(name = "bookings")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PACKAGE)
public class Booking {
    public enum Status { CONFIRMED, CANCELLED, REFUNDED }

    @Id
    private UUID id;
    private String reference;
    private UUID reservationId;
    private UUID userId;
    private UUID eventId;
    @Enumerated(EnumType.STRING)
    private Status status;
    private int totalCents;
    private Instant createdAt;
    private Instant cancelledAt;

    void cancel() {
        require(Status.CONFIRMED, Status.CANCELLED);
        status = Status.CANCELLED;
        cancelledAt = Instant.now();
    }

    void refunded() {
        require(Status.CANCELLED, Status.REFUNDED);
        status = Status.REFUNDED;
    }

    private void require(Status expected, Status next) {
        if (status != expected) {
            throw new IllegalStateException("Booking " + reference + " cannot go from " + status + " to " + next);
        }
    }
}
