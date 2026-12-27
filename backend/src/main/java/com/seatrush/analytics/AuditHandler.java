package com.seatrush.analytics;

import com.seatrush.common.AuditLog;
import com.seatrush.messaging.EventHandler;
import com.seatrush.messaging.EventMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Copies every domain event into the permanent history. */
@Component
@RequiredArgsConstructor
class AuditHandler implements EventHandler {
    private final AuditLog audit;

    @Override
    public String consumer() {
        return "audit";
    }

    @Override
    public void handle(EventMessage m) {
        String subject = m.text("reference") != null ? m.text("reference")
                : m.text("paymentId") != null ? m.text("paymentId") : m.text("ticketId") != null ? m.text("ticketId") : m.text("reservationId");
        audit.record(m.occurredAt(), "system", m.type(), subject, m.data());
    }
}
