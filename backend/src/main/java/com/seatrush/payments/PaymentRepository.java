package com.seatrush.payments;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface PaymentRepository extends JpaRepository<Payment, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payment p where p.id = :id")
    Optional<Payment> lock(UUID id);

    /** Reads only the immutable reservation id, so the reservation can be locked before the payment. */
    @Query("select p.reservationId from Payment p where p.id = :id")
    Optional<UUID> reservationIdOf(UUID id);

    Optional<Payment> findByUserIdAndIdempotencyKey(UUID userId, String key);

    Optional<Payment> findByReservationIdAndStatus(UUID reservationId, Payment.Status status);
}
