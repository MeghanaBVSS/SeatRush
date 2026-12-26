package com.seatrush.common;

import jakarta.annotation.PostConstruct;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Fails fast on missing or weak secrets instead of silently running with an insecure default. */
@Component
@RequiredArgsConstructor
class SecretsCheck {
    private static final int MIN_LENGTH = 32;
    private final SeatRushProperties props;

    @PostConstruct
    void verify() {
        Map<String, String> required = new LinkedHashMap<>();
        required.put("JWT_SECRET", props.auth().jwtSecret());
        required.put("ADMISSION_SECRET", props.waitingRoom().tokenSecret());
        required.put("TICKET_SECRET", props.bookings().ticketSecret());
        if ("mock".equals(props.payments().provider())) {
            required.put("MOCK_WEBHOOK_SECRET", props.payments().mockWebhookSecret());
        }
        required.forEach((name, value) -> {
            if (value == null || value.length() < MIN_LENGTH) {
                throw new IllegalStateException(name + " must be set to at least " + MIN_LENGTH + " characters");
            }
        });
        if (required.values().stream().distinct().count() != required.size()) {
            throw new IllegalStateException("Each SeatRush secret must be different from the others");
        }
    }
}
