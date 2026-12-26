package com.seatrush.bookings;

import java.util.UUID;

/** Implemented by the payments module, which keeps bookings independent of payment providers. */
public interface RefundPort {
    /** Queues a refund in the caller's transaction. The provider is called later. */
    void requestRefund(UUID reservationId, UUID bookingId, String reason);
}
