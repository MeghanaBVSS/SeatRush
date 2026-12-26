package com.seatrush.payments;

import com.seatrush.common.ApiException;
import com.seatrush.payments.PaymentProvider.Statement;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class WebhookProcessor {
    private final PaymentProvider provider;
    private final SettlementService settlement;

    SettlementService.Result receive(String providerName, String payload, String signature) {
        if (!provider.name().equals(providerName)) {
            throw ApiException.notFound("Webhook endpoint");
        }
        Statement statement = provider.parseWebhook(payload, signature);
        if (statement == null) {
            return SettlementService.Result.IGNORED;
        }
        SettlementService.Result result = settlement.apply(statement);
        log.info("Webhook {} for payment {}: {} {}", statement.eventId(), statement.paymentId(), statement.outcome(), result);
        return result;
    }
}
