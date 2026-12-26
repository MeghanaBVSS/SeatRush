package com.seatrush.payments;

import com.seatrush.common.CurrentUser;
import com.seatrush.common.SeatRushProperties;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
class PaymentController {
    record StartRequest(@NotNull UUID reservationId) {}

    record Config(String provider, String publishableKey) {}

    private final PaymentService payments;
    private final WebhookProcessor webhooks;
    private final SeatRushProperties props;

    @GetMapping("/api/payments/config")
    Config config() {
        boolean stripe = "stripe".equals(props.payments().provider());
        return new Config(props.payments().provider(), stripe ? props.payments().stripePublishableKey() : null);
    }

    @PostMapping("/api/payments")
    @ResponseStatus(HttpStatus.CREATED)
    PaymentService.Started start(@Valid @RequestBody StartRequest body,
                                 @RequestHeader("Idempotency-Key") @Size(min = 8, max = 100) String key) {
        return payments.start(CurrentUser.id(), body.reservationId(), key);
    }

    @GetMapping("/api/payments/{id}")
    PaymentService.View get(@PathVariable UUID id) {
        return payments.get(CurrentUser.id(), id);
    }

    /** The raw body is needed, because the signature covers its exact bytes. */
    @PostMapping("/api/webhooks/{provider}")
    Map<String, String> webhook(@PathVariable String provider, @RequestBody String payload,
                                @RequestHeader(name = "Stripe-Signature", required = false) String stripeSignature,
                                @RequestHeader(name = "X-Mock-Signature", required = false) String mockSignature) {
        String signature = "stripe".equals(provider) ? stripeSignature : mockSignature;
        return Map.of("result", webhooks.receive(provider, payload, signature).name());
    }
}
