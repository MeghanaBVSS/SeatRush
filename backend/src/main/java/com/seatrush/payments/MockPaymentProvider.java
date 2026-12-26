package com.seatrush.payments;

import com.seatrush.common.Hmac;
import com.seatrush.common.SeatRushProperties;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * MOCK, NOT A REAL PROCESSOR. Behaves like an external provider with its own ledger, idempotency keys and signed
 * webhooks, but its outcomes are chosen by the caller, which makes tests and load runs reproducible.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "seatrush.payments.provider", havingValue = "mock", matchIfMissing = true)
class MockPaymentProvider implements PaymentProvider {
    enum Choice { APPROVE, DECLINE, DELAY }

    record SignedWebhook(String payload, String signature) {}

    private record Charge(String ref, UUID paymentId, int amountCents, String status) {}

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final SeatRushProperties props;

    @Override
    public String name() {
        return "mock";
    }

    @Override
    public Intent createIntent(UUID paymentId, int amountCents, String currency, String description) {
        String ref = "mock_" + paymentId.toString().replace("-", "");
        jdbc.sql("""
                INSERT INTO mock_provider_charges (ref, idempotency_key, payment_id, amount_cents, status)
                VALUES (?, ?, ?, ?, 'OPEN') ON CONFLICT DO NOTHING""")
                .params(ref, "create-" + paymentId, paymentId, amountCents).update();
        return new Intent(ref, null);
    }

    /** What the customer's bank decides. Only an OPEN charge can change, so a repeated confirmation charges once. */
    SignedWebhook decide(String ref, Choice choice) {
        jdbc.sql("UPDATE mock_provider_charges SET status = :status, deliver_at = now() + make_interval(secs => :delay) WHERE ref = :ref AND status = 'OPEN'")
                .param("status", choice == Choice.DECLINE ? "DECLINED" : "SUCCEEDED")
                // Direct delivery happens right after this call; the scheduled delivery is the provider's retry.
                .param("delay", (choice == Choice.DELAY ? props.payments().mockDelay() : Duration.ofSeconds(5)).toMillis() / 1000.0)
                .param("ref", ref).update();
        return choice == Choice.DELAY ? null : webhook(ref);
    }

    SignedWebhook webhook(String ref) {
        Charge c = charge(ref);
        String payload = json.writeValueAsString(Map.of("id", "evt_" + c.ref() + "_" + c.status().toLowerCase(),
                "status", c.status(), "ref", c.ref(), "paymentId", c.paymentId(), "amount", c.amountCents()));
        return new SignedWebhook(payload, Hmac.sha256Hex(props.payments().mockWebhookSecret(), payload));
    }

    void delivered(String ref) {
        jdbc.sql("UPDATE mock_provider_charges SET deliver_at = NULL WHERE ref = ?").param(ref).update();
    }

    @Override
    public Statement fetch(UUID paymentId, String ref) {
        return statement(charge(ref));
    }

    @Override
    public Statement cancel(UUID paymentId, String ref) {
        jdbc.sql("UPDATE mock_provider_charges SET status = 'CANCELLED' WHERE ref = ? AND status = 'OPEN'").param(ref).update();
        return statement(charge(ref));
    }

    @Override
    public String refund(UUID paymentId, String ref, int amountCents) {
        String refundRef = "mock_re_" + paymentId.toString().replace("-", "");
        jdbc.sql("UPDATE mock_provider_charges SET refund_ref = ? WHERE ref = ? AND status = 'SUCCEEDED' AND refund_ref IS NULL")
                .params(refundRef, ref).update();
        return refundRef;
    }

    @Override
    public Statement parseWebhook(String payload, String signature) {
        if (!Hmac.matches(Hmac.sha256Hex(props.payments().mockWebhookSecret(), payload), signature)) {
            throw new InvalidSignatureException();
        }
        JsonNode n = json.readTree(payload);
        return new Statement(name(), n.get("id").asString(), outcome(n.get("status").asString()),
                UUID.fromString(n.get("paymentId").asString()), n.get("ref").asString(), n.get("amount").asInt(),
                reason(n.get("status").asString()));
    }

    private Statement statement(Charge c) {
        return new Statement(name(), "lookup:" + c.ref() + ":" + c.status(), outcome(c.status()), c.paymentId(), c.ref(),
                c.amountCents(), reason(c.status()));
    }

    private Charge charge(String ref) {
        return jdbc.sql("SELECT ref, payment_id, amount_cents, status FROM mock_provider_charges WHERE ref = ?")
                .param(ref).query(Charge.class).single();
    }

    private static Outcome outcome(String status) {
        return switch (status) {
            case "SUCCEEDED" -> Outcome.SUCCEEDED;
            case "DECLINED" -> Outcome.FAILED;
            case "CANCELLED" -> Outcome.CANCELLED;
            default -> Outcome.OPEN;
        };
    }

    private static String reason(String status) {
        return switch (status) {
            case "DECLINED" -> "Your bank declined the payment";
            case "CANCELLED" -> "Payment window closed";
            default -> null;
        };
    }
}
