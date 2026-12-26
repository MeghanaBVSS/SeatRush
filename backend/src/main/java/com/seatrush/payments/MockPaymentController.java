package com.seatrush.payments;

import com.seatrush.common.CurrentUser;
import com.seatrush.common.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Stands in for the provider's hosted card form. Does not exist when a real provider is configured. */
@Slf4j
@RestController
@RequestMapping("/api/payments/{id}/mock")
@RequiredArgsConstructor
@ConditionalOnProperty(name = "seatrush.payments.provider", havingValue = "mock", matchIfMissing = true)
class MockPaymentController {
    record Decision(@NotNull MockPaymentProvider.Choice choice) {}

    private final MockPaymentProvider provider;
    private final WebhookProcessor webhooks;
    private final PaymentRepository payments;
    private final PaymentService service;
    private final JdbcClient jdbc;

    @PostMapping
    PaymentService.View decide(@PathVariable UUID id, @Valid @RequestBody Decision body) {
        Payment p = payments.findById(id).filter(x -> x.getUserId().equals(CurrentUser.id()))
                .orElseThrow(() -> ApiException.notFound("Payment"));
        if (p.getProviderRef() == null) {
            throw ApiException.conflict("PAYMENT_NOT_READY", "The payment is still being prepared");
        }
        MockPaymentProvider.SignedWebhook hook = provider.decide(p.getProviderRef(), body.choice());
        if (hook != null) {
            webhooks.receive("mock", hook.payload(), hook.signature());
            provider.delivered(p.getProviderRef());
        }
        return service.get(CurrentUser.id(), id);
    }

    /** Delivers delayed webhooks and redelivers any whose first attempt failed. */
    @Scheduled(fixedDelay = 1_000)
    void deliverDue() {
        List<String> due = jdbc.sql("SELECT ref FROM mock_provider_charges WHERE deliver_at <= now() ORDER BY deliver_at LIMIT 100")
                .query(String.class).list();
        for (String ref : due) {
            try {
                MockPaymentProvider.SignedWebhook hook = provider.webhook(ref);
                webhooks.receive("mock", hook.payload(), hook.signature());
                provider.delivered(ref);
            } catch (RuntimeException e) {
                log.warn("Mock webhook for {} failed, will retry: {}", ref, e.toString());
            }
        }
    }
}
