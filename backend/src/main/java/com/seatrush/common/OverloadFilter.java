package com.seatrush.common;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Answers "busy, try again" at once when too many requests are already in progress. Virtual threads never run out, so
 * without this an overloaded server accepts everything, fills its heap with half-finished requests and dies.
 * People who are already buying keep going for longer than people who are browsing or waiting in line.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class OverloadFilter extends OncePerRequestFilter {
    private static final List<String> BUYING = List.of("/api/reservations", "/api/payments", "/api/webhooks", "/api/bookings");

    private final AtomicInteger inProgress = new AtomicInteger();
    private final int limit;
    private final Counter shed;

    OverloadFilter(SeatRushProperties props, MeterRegistry metrics) {
        limit = props.maxConcurrentRequests();
        shed = Counter.builder("seatrush.requests.shed").description("Requests refused because the server was full").register(metrics);
        Gauge.builder("seatrush.requests.in.progress", inProgress, AtomicInteger::get).register(metrics);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean buying = BUYING.stream().anyMatch(request.getRequestURI()::startsWith);
        try {
            if (inProgress.incrementAndGet() > (buying ? 2 * limit : limit)) {
                shed.increment();
                response.setStatus(503);
                response.setHeader("Retry-After", "2");
                response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
                response.getWriter().write("{\"status\":503,\"code\":\"BUSY\",\"detail\":\"We are very busy. Please retry in a moment.\"}");
                return;
            }
            chain.doFilter(request, response);
        } finally {
            inProgress.decrementAndGet();
        }
    }
}
