package com.seatrush.payments;

import com.seatrush.common.Breakers;
import com.seatrush.common.SeatRushProperties;
import com.stripe.StripeClient;
import com.stripe.exception.EventDataObjectDeserializationException;
import com.stripe.exception.SignatureVerificationException;
import com.stripe.exception.StripeException;
import com.stripe.model.Event;
import com.stripe.model.PaymentIntent;
import com.stripe.model.StripeObject;
import com.stripe.net.RequestOptions;
import com.stripe.net.Webhook;
import com.stripe.param.PaymentIntentCreateParams;
import com.stripe.param.RefundCreateParams;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Stripe PaymentIntents. Card details go straight from the browser to Stripe and never reach SeatRush. */
@Component
@ConditionalOnProperty(name = "seatrush.payments.provider", havingValue = "stripe")
class StripePaymentProvider implements PaymentProvider {
    private static final String PAYMENT_ID = "seatrush_payment_id";

    private final StripeClient stripe;
    private final String webhookSecret;
    private final CircuitBreaker breaker;

    StripePaymentProvider(SeatRushProperties props, Breakers breakers) {
        this.breaker = breakers.of(Breakers.PAYMENTS);
        SeatRushProperties.Payments cfg = props.payments();
        if (!cfg.stripeSecretKey().startsWith("sk_test_") && !cfg.stripeSecretKey().startsWith("rk_test_")) {
            throw new IllegalStateException("SeatRush only runs with a Stripe test-mode key");
        }
        if (cfg.stripeWebhookSecret().isBlank()) {
            throw new IllegalStateException("STRIPE_WEBHOOK_SECRET is required with the stripe provider");
        }
        StripeClient.StripeClientBuilder builder = StripeClient.builder().setApiKey(cfg.stripeSecretKey())
                .setMaxNetworkRetries(2).setConnectTimeout(5_000).setReadTimeout(15_000);
        if (!cfg.stripeApiBase().isBlank()) {
            builder.setApiBase(cfg.stripeApiBase());
        }
        this.stripe = builder.build();
        this.webhookSecret = cfg.stripeWebhookSecret();
    }

    @Override
    public String name() {
        return "stripe";
    }

    @Override
    public Intent createIntent(UUID paymentId, int amountCents, String currency, String description) {
        PaymentIntentCreateParams params = PaymentIntentCreateParams.builder()
                .setAmount((long) amountCents).setCurrency(currency).setDescription(description)
                .setAutomaticPaymentMethods(PaymentIntentCreateParams.AutomaticPaymentMethods.builder().setEnabled(true)
                        .setAllowRedirects(PaymentIntentCreateParams.AutomaticPaymentMethods.AllowRedirects.NEVER).build())
                .putMetadata(PAYMENT_ID, paymentId.toString()).build();
        return call(() -> {
            PaymentIntent intent = stripe.v1().paymentIntents().create(params, key("create-" + paymentId));
            return new Intent(intent.getId(), intent.getClientSecret());
        });
    }

    @Override
    public Statement fetch(UUID paymentId, String ref) {
        return call(() -> statement(paymentId, stripe.v1().paymentIntents().retrieve(ref)));
    }

    @Override
    public Statement cancel(UUID paymentId, String ref) {
        return call(() -> {
            PaymentIntent intent = stripe.v1().paymentIntents().retrieve(ref);
            boolean closed = "succeeded".equals(intent.getStatus()) || "canceled".equals(intent.getStatus());
            return statement(paymentId, closed ? intent : stripe.v1().paymentIntents().cancel(ref));
        });
    }

    @Override
    public String refund(UUID paymentId, String ref, int amountCents) {
        RefundCreateParams params = RefundCreateParams.builder().setPaymentIntent(ref).setAmount((long) amountCents).build();
        return call(() -> stripe.v1().refunds().create(params, key("refund-" + paymentId)).getId());
    }

    @Override
    public Statement parseWebhook(String payload, String signature) {
        Event event;
        try {
            event = Webhook.constructEvent(payload, signature == null ? "" : signature, webhookSecret);
        } catch (SignatureVerificationException e) {
            throw new InvalidSignatureException();
        }
        Outcome outcome = switch (event.getType()) {
            case "payment_intent.succeeded" -> Outcome.SUCCEEDED;
            case "payment_intent.payment_failed" -> Outcome.ATTEMPT_FAILED;
            case "payment_intent.canceled" -> Outcome.CANCELLED;
            default -> null;
        };
        if (outcome == null || !(object(event) instanceof PaymentIntent intent) || !intent.getMetadata().containsKey(PAYMENT_ID)) {
            return null;
        }
        return new Statement(name(), event.getId(), outcome, UUID.fromString(intent.getMetadata().get(PAYMENT_ID)),
                intent.getId(), received(intent), reason(intent));
    }

    private static StripeObject object(Event event) {
        return event.getDataObjectDeserializer().getObject().orElseGet(() -> {
            try { // the account's API version differs from the library's; the fields used here are stable
                return event.getDataObjectDeserializer().deserializeUnsafe();
            } catch (EventDataObjectDeserializationException e) {
                throw new IllegalStateException("Unreadable Stripe event " + event.getId(), e);
            }
        });
    }

    private Statement statement(UUID paymentId, PaymentIntent intent) {
        Outcome outcome = switch (intent.getStatus()) {
            case "succeeded" -> Outcome.SUCCEEDED;
            case "canceled" -> Outcome.CANCELLED;
            default -> Outcome.OPEN;
        };
        return new Statement(name(), "lookup:" + intent.getId() + ":" + intent.getStatus(), outcome, paymentId, intent.getId(),
                received(intent), reason(intent));
    }

    private static int received(PaymentIntent intent) {
        return intent.getAmountReceived() == null ? 0 : intent.getAmountReceived().intValue();
    }

    private static String reason(PaymentIntent intent) {
        return intent.getLastPaymentError() == null ? null : intent.getLastPaymentError().getMessage();
    }

    private static RequestOptions key(String idempotencyKey) {
        return RequestOptions.builder().setIdempotencyKey(idempotencyKey).build();
    }

    private interface StripeCall<T> {
        T run() throws StripeException;
    }

    private <T> T call(StripeCall<T> call) {
        try {
            return breaker.executeCallable(call::run);
        } catch (Exception e) {
            throw new PaymentProviderException(e);
        }
    }
}
