package com.seatrush.reservations;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface ReservationRepository extends JpaRepository<Reservation, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Reservation r where r.id = :id")
    Optional<Reservation> lock(UUID id);

    Optional<Reservation> findByUserIdAndIdempotencyKey(UUID userId, String key);

    Optional<Reservation> findByUserIdAndEventIdAndStatus(UUID userId, UUID eventId, Reservation.Status status);
}
