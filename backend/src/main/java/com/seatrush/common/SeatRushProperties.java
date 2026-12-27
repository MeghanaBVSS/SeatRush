package com.seatrush.common;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** All application settings. Secrets have no defaults; {@link SecretsCheck} rejects missing ones at startup. */
@ConfigurationProperties("seatrush")
public record SeatRushProperties(
        String publicUrl,
        List<String> allowedOrigins,
        int maxConcurrentRequests,
        Auth auth,
        Reservations reservations,
        WaitingRoom waitingRoom,
        Payments payments,
        Bookings bookings,
        Messaging messaging,
        Seed seed,
        Lab lab) {

    public record Auth(String jwtSecret, Duration accessTtl, Duration refreshTtl, Duration refreshReuseLeeway, boolean secureCookies,
                       int maxLoginFailures, Duration lockout, int registrationsPerHour, int writesPerMinute) {}

    public record Reservations(Duration hold) {}

    public record WaitingRoom(String tokenSecret, Duration sessionTtl, Duration disconnectAfter) {}

    public record Payments(String provider, String mockWebhookSecret, Duration mockDelay, String stripeSecretKey,
                           String stripePublishableKey, String stripeWebhookSecret, String stripeApiBase,
                           Duration reconcileAfter) {}

    public record Bookings(String ticketSecret, Duration cancellationCutoff, Duration gateOpensBefore, Duration transferTtl) {}

    public record Messaging(String transport) {}

    /** The Engineering Lab sends real load to this instance, so it stays off unless an environment asks for it. */
    public record Lab(boolean enabled) {}

    public record Seed(boolean enabled, String adminPassword, String customerPassword) {}
}
