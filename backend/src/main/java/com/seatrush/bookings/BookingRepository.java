package com.seatrush.bookings;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface BookingRepository extends JpaRepository<Booking, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Booking b where b.id = :id")
    Optional<Booking> lock(UUID id);

    @Query("select b.id from Booking b where b.eventId = :eventId and b.status = com.seatrush.bookings.Booking.Status.CONFIRMED")
    List<UUID> confirmedIds(UUID eventId);
}
