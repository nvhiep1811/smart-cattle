package com.smartcattle.core_service.integration.ai.gateway;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;

/** Per-breaker open-state deadline tracker backed by event transitions and an injectable clock. */
final class CircuitCooldowns {
    static final int OPEN_WAIT_SECONDS = 30;
    private static final Duration OPEN_WAIT = Duration.ofSeconds(OPEN_WAIT_SECONDS);

    private static final class IdentityKey {
        private final CircuitBreaker circuit;
        private IdentityKey(CircuitBreaker circuit) { this.circuit = circuit; }
        @Override public int hashCode() { return System.identityHashCode(circuit); }
        @Override public boolean equals(Object other) {
            return other instanceof IdentityKey key && this.circuit == key.circuit;
        }
    }

    private final Clock clock;
    private final Map<IdentityKey, Instant> openUntil = new ConcurrentHashMap<>();

    CircuitCooldowns(Clock clock) {
        this.clock = Objects.requireNonNull(clock);
    }

    CircuitBreaker newCircuit(String name) {
        CircuitBreaker circuit = CircuitBreaker.of(name, CircuitBreakerConfig.custom()
                .clock(clock)
                .slidingWindowSize(10)
                .minimumNumberOfCalls(5)
                .failureRateThreshold(50)
                .waitDurationInOpenState(OPEN_WAIT)
                .permittedNumberOfCallsInHalfOpenState(1)
                .recordException(error -> error instanceof GatewayAttemptFailure failure && failure.kind().allowsFallback())
                .build());
        IdentityKey key = new IdentityKey(circuit);
        circuit.getEventPublisher()
                .onStateTransition(event -> {
                    if (event.getStateTransition().getToState() == CircuitBreaker.State.OPEN) {
                        openUntil.put(key, clock.instant().plus(OPEN_WAIT));
                    } else {
                        openUntil.remove(key);
                    }
                })
                .onReset(ignored -> openUntil.remove(key));
        return circuit;
    }

    Integer remainingOpenSeconds(CircuitBreaker circuit) {
        if (circuit == null || circuit.getState() != CircuitBreaker.State.OPEN) return null;
        Instant deadline = openUntil.get(new IdentityKey(circuit));
        if (deadline == null) return null;
        Duration remaining = Duration.between(clock.instant(), deadline);
        if (remaining.isZero() || remaining.isNegative()) return null;
        long seconds = remaining.getSeconds() + (remaining.getNano() > 0 ? 1L : 0L);
        return Math.toIntExact(Math.min(Math.max(seconds, 1L), OPEN_WAIT_SECONDS));
    }

    void untrack(CircuitBreaker circuit) {
        if (circuit != null) openUntil.remove(new IdentityKey(circuit));
    }

    void clear() {
        openUntil.clear();
    }
}
