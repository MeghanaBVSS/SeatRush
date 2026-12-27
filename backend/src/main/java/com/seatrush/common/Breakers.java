package com.seatrush.common;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.micrometer.tagged.TaggedCircuitBreakerMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.stereotype.Component;

/**
 * Circuit breakers for the three things SeatRush can lose and still sell tickets. While one is open, callers take their
 * fallback at once instead of waiting for a timeout that they already know is coming.
 */
@Slf4j
@Component
public class Breakers {
    public static final String REDIS = "redis";
    public static final String KAFKA = "kafka";
    public static final String PAYMENTS = "payment-provider";

    public record State(String name, String state, float failureRate, long rejected) {}

    private final CircuitBreakerRegistry registry;

    public Breakers(MeterRegistry metrics) {
        registry = CircuitBreakerRegistry.of(CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.TIME_BASED).slidingWindowSize(10)
                .minimumNumberOfCalls(5).failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(5)).automaticTransitionFromOpenToHalfOpenEnabled(true)
                .permittedNumberOfCallsInHalfOpenState(3).build());
        for (String name : List.of(REDIS, KAFKA, PAYMENTS)) {
            registry.circuitBreaker(name).getEventPublisher().onStateTransition(e ->
                    log.warn("Circuit breaker {}: {}", name, e.getStateTransition()));
        }
        TaggedCircuitBreakerMetrics.ofCircuitBreakerRegistry(registry).bindTo(metrics);
    }

    public CircuitBreaker of(String name) {
        return registry.circuitBreaker(name);
    }

    /** An open breaker looks like any other Redis failure, so every caller's existing fallback applies. */
    public <T> T redis(Supplier<T> call) {
        try {
            return of(REDIS).executeSupplier(call);
        } catch (CallNotPermittedException e) {
            throw new RedisConnectionFailureException("Redis circuit breaker is open");
        }
    }

    public List<State> states() {
        return List.of(REDIS, KAFKA, PAYMENTS).stream().map(this::of).map(b -> new State(b.getName(), b.getState().name(),
                Math.max(0, b.getMetrics().getFailureRate()), b.getMetrics().getNumberOfNotPermittedCalls())).toList();
    }
}
