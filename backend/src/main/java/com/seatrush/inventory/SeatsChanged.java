package com.seatrush.inventory;

import java.util.List;
import java.util.UUID;

/** Published inside the transaction and broadcast to browsers after it commits. */
public record SeatsChanged(UUID eventId, List<Long> seatIds, SeatStatus status) {}
