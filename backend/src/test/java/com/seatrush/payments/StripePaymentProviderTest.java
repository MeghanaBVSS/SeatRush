package com.seatrush.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.seatrush.common.Hmac;
import com.seatrush.common.Breakers;
import com.seatrush.common.SeatRushProperties;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import com.seatrush.payments.PaymentProvider.Outcome;
import com.seatrush.payments.PaymentProvider.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Signature and event mapping, without network. Calls against the real Stripe sandbox need test keys. */
class StripePaymentProviderTest {
    private static final String SECRET = "whsec_unit_test_only";
    private final StripePaymentProvider provider = provider("sk_test_unit");
    private final UUID payment = UUID.randomUUID();

    static StripePaymentProvider provider(String key) {
        return new StripePaymentProvider(new SeatRushProperties(null, null, 0, null, null, null,
                new SeatRushProperties.Payments("stripe", null, Duration.ZERO, key, "pk_test_unit", SECRET, "", Duration.ZERO), null, null, null, null), new Breakers(new SimpleMeterRegistry()));
    }

    /** Port 1 refuses connections, which is what a provider outage looks like from here. */
    @Test
    void stopsCallingAProviderThatDoesNotAnswer() {
        Breakers breakers = new Breakers(new SimpleMeterRegistry());
        StripePaymentProvider provider = new StripePaymentProvider(new SeatRushProperties(null, null, 0, null, null, null,
                new SeatRushProperties.Payments("stripe", null, Duration.ZERO, "sk_test_unit", "pk_test_unit", SECRET, "http://127.0.0.1:1", Duration.ZERO),
                null, null, null, null), breakers);
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> provider.fetch(UUID.randomUUID(), "pi_x")).isInstanceOf(PaymentProviderException.class);
        }
        assertThat(breakers.of(Breakers.PAYMENTS).getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThatThrownBy(() -> provider.fetch(UUID.randomUUID(), "pi_x")).isInstanceOf(PaymentProviderException.class)
                .hasCauseInstanceOf(CallNotPermittedException.class).hasMessageContaining("You have not been charged");
    }

    @ParameterizedTest
    @CsvSource({"payment_intent.succeeded,SUCCEEDED", "payment_intent.payment_failed,ATTEMPT_FAILED", "payment_intent.canceled,CANCELLED"})
    void mapsVerifiedEvents(String type, Outcome expected) {
        String body = event(type, "\"seatrush_payment_id\":\"" + payment + "\"");
        Statement s = provider.parseWebhook(body, sign(body, Instant.now()));
        assertThat(s.outcome()).isEqualTo(expected);
        assertThat(s.paymentId()).isEqualTo(payment);
        assertThat(s.eventId()).isEqualTo("evt_1");
        assertThat(s.amountCents()).isEqualTo(4200);
    }

    @Test
    void ignoresUnrelatedEvents() {
        String other = event("charge.updated", "\"seatrush_payment_id\":\"" + payment + "\"");
        assertThat(provider.parseWebhook(other, sign(other, Instant.now()))).isNull();
        String foreign = event("payment_intent.succeeded", "\"shop\":\"someone else\"");
        assertThat(provider.parseWebhook(foreign, sign(foreign, Instant.now()))).isNull();
    }

    @Test
    void rejectsForgedOldAndMissingSignatures() {
        String body = event("payment_intent.succeeded", "\"seatrush_payment_id\":\"" + payment + "\"");
        assertThatThrownBy(() -> provider.parseWebhook(body + " ", sign(body, Instant.now()))).isInstanceOf(InvalidSignatureException.class);
        assertThatThrownBy(() -> provider.parseWebhook(body, sign(body, Instant.now().minusSeconds(900)))).isInstanceOf(InvalidSignatureException.class);
        assertThatThrownBy(() -> provider.parseWebhook(body, null)).isInstanceOf(InvalidSignatureException.class);
    }

    @Test
    void refusesLiveKeys() {
        assertThatThrownBy(() -> provider("sk_live_never")).hasMessageContaining("test-mode");
    }

    private static String event(String type, String metadata) {
        return """
                {"id":"evt_1","object":"event","api_version":"2024-06-20","created":1,"livemode":false,"type":"%s",
                 "data":{"object":{"id":"pi_1","object":"payment_intent","amount":4200,"amount_received":4200,"currency":"usd",
                 "status":"succeeded","metadata":{%s}}}}""".formatted(type, metadata);
    }

    private static String sign(String body, Instant at) {
        return "t=" + at.getEpochSecond() + ",v1=" + Hmac.sha256Hex(SECRET, at.getEpochSecond() + "." + body);
    }
}
