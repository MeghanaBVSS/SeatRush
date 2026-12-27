package com.seatrush.payments;

import static org.assertj.core.api.Assertions.assertThat;

import com.seatrush.common.Breakers;
import com.seatrush.common.SeatRushProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Checks that our requests match Stripe's published API, using Stripe's own stripe-mock server. It validates
 * requests against the OpenAPI spec but keeps no state, so it does not replace a run against the sandbox.
 */
@Testcontainers
class StripeContractIT {
    @Container
    static final GenericContainer<?> STRIPE = new GenericContainer<>("stripe/stripe-mock:v0.197.0").withExposedPorts(12111);

    @Test
    void requestsAreAcceptedByTheStripeApiSpecification() {
        StripePaymentProvider provider = new StripePaymentProvider(new SeatRushProperties(null, null, 0, null, null, null,
                new SeatRushProperties.Payments("stripe", null, Duration.ZERO, "sk_test_123", "pk_test_123", "whsec_test",
                        "http://" + STRIPE.getHost() + ":" + STRIPE.getMappedPort(12111), Duration.ZERO), null, null, null, null), new Breakers(new SimpleMeterRegistry()));
        UUID id = UUID.randomUUID();
        PaymentProvider.Intent intent = provider.createIntent(id, 4200, "usd", "Test");
        assertThat(intent.ref()).startsWith("pi_");
        assertThat(intent.clientSecret()).isNotBlank();
        assertThat(provider.fetch(id, intent.ref()).paymentId()).isEqualTo(id);
        assertThat(provider.cancel(id, intent.ref())).isNotNull();
        assertThat(provider.refund(id, intent.ref(), 4200)).startsWith("re_");
    }
}
