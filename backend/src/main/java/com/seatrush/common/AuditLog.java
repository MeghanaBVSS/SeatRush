package com.seatrush.common;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Append-only operational history shown in the admin console. */
@Component
@RequiredArgsConstructor
public class AuditLog {
    private final JdbcClient jdbc;
    private final JsonMapper json;

    public void record(Instant at, String actor, String action, String subject, Map<String, ?> details) {
        jdbc.sql("INSERT INTO audit_log (occurred_at, actor, action, subject, details) VALUES (?, ?, ?, ?, ?::jsonb)")
                .params(at.atOffset(ZoneOffset.UTC), actor, action, subject, json.writeValueAsString(details))
                .update();
    }
}
