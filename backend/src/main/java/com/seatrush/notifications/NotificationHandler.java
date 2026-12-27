package com.seatrush.notifications;

import com.seatrush.messaging.EventHandler;
import com.seatrush.messaging.EventMessage;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Creates in-app notifications. An email or SMS sender would plug in here behind the same deduplication. */
@Component
@RequiredArgsConstructor
class NotificationHandler implements EventHandler {
    private final JdbcClient jdbc;

    @Override
    public String consumer() {
        return "notifications";
    }

    @Override
    public void handle(EventMessage m) {
        switch (m.type()) {
            case "BookingConfirmed" -> notify(m, "You're going to " + m.text("eventTitle"),
                    "Booking " + m.text("reference") + " is confirmed. Your tickets are ready.", "/account/bookings/" + m.text("bookingId"));
            case "BookingCancelled" -> notify(m, "Booking " + m.text("reference") + " cancelled",
                    "Your " + money(m, "totalCents") + " refund for " + m.text("eventTitle") + " is on its way.",
                    "/account/bookings/" + m.text("bookingId"));
            case "ReservationExpired" -> notify(m, "Your hold ended",
                    "The seats you held for " + m.text("eventTitle") + " were released.", null);
            case "PaymentCompensated" -> notify(m, "Payment returned",
                    "Your " + money(m, "amountCents") + " payment arrived too late to secure the seats, so we are refunding it in full.", null);
            case "RefundCompleted" -> notify(m, "Refund complete", money(m, "amountCents") + " has been returned to you.",
                    m.text("bookingId") == null ? null : "/account/bookings/" + m.text("bookingId"));
            case "TicketTransferred" -> notify(m, "Ticket accepted", m.text("toEmail") + " now holds your ticket for " + m.text("eventTitle")
                    + ". Your copy of its code no longer works.", "/account/bookings/" + m.text("bookingId"));
            default -> { /* not of interest to customers */ }
        }
    }

    private void notify(EventMessage m, String title, String body, String link) {
        jdbc.sql("INSERT INTO notifications (id, user_id, title, body, link) VALUES (?, ?, ?, ?, ?)")
                .params(UUID.randomUUID(), m.uuid("userId"), title, body, link).update();
    }

    private static String money(EventMessage m, String field) {
        return String.format(Locale.US, "$%,.2f", ((Number) m.data().get(field)).intValue() / 100.0);
    }
}
