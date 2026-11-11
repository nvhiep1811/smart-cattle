package com.smartcattle.core_service.integration.ai.gemini;

// Historical characterization fixture, excluded from production artifacts.

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

/** Provider guard: reject excess work without dispatch and hold admission through body consumption. */
public final class GeminiCallGuard {
    private final Semaphore permits;

    public GeminiCallGuard() { this(8); }

    public GeminiCallGuard(int maxConcurrentCalls) {
        if (maxConcurrentCalls < 1) throw new IllegalArgumentException("Gemini concurrency must be positive");
        permits = new Semaphore(maxConcurrentCalls);
    }
    private final CircuitBreaker circuit = CircuitBreaker.of("gemini", CircuitBreakerConfig.custom()
            .slidingWindowSize(10)
            .minimumNumberOfCalls(5)
            .failureRateThreshold(50)
            .waitDurationInOpenState(Duration.ofSeconds(30))
            .permittedNumberOfCallsInHalfOpenState(1)
            .recordException(error -> error instanceof AppException app
                    && app.getErrorCode() == ErrorCode.SERVICE_UNAVAILABLE)
            .build());

    public <T> T execute(Supplier<T> request) {
        if (!permits.tryAcquire()) {
            throw new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE,
                    "Agent provider is busy", AiFailureEvidence.NO_DISPATCH);
        }
        try {
            return circuit.executeSupplier(request);
        } catch (CallNotPermittedException exception) {
            throw new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE,
                    "Agent planner is temporarily unavailable", AiFailureEvidence.NO_DISPATCH);
        } finally {
            permits.release();
        }
    }
}
