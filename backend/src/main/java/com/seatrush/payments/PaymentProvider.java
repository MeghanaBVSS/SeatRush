package com.seatrush.payments;

import java.util.UUID;

/** Boundary to an external payment processor. Every call carries an idempotency key and is safe to repeat. */
public interface PaymentProvider {
    record Intent(String ref, String clientSecret) {}

    enum Outcome { SUCCEEDED, ATTEMPT_FAILED, FAILED, CANCELLED, OPEN }

    /** A provider's statement about one payment, from a verified webhook or from a status lookup. */
    record Statement(String provider, String eventId, Outcome outcome, UUID paymentId, String ref, int amountCents, String reason) {}

    String name();

    Intent createIntent(UUID paymentId, int amountCents, String currency, String description);

    Statement fetch(UUID paymentId, String ref);

    /** Asks the provider to stop the payment. Returns what actually happened, which may be SUCCEEDED. */
    Statement cancel(UUID paymentId, String ref);

    /** Returns the provider's refund reference. */
    String refund(UUID paymentId, String ref, int amountCents);

    /** Verifies the signature first. Throws on a bad signature and returns null for irrelevant events. */
    Statement parseWebhook(String payload, String signature);
}
