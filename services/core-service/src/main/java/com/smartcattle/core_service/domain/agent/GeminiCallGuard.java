package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;

import java.time.Duration;
import java.util.function.Supplier;

/** Per-planner circuit: provider failures cannot keep sending requests indefinitely. */
final class GeminiCallGuard {
    private final CircuitBreaker circuit = CircuitBreaker.of("gemini", CircuitBreakerConfig.custom()
            .slidingWindowSize(10)
            .minimumNumberOfCalls(5)
            .failureRateThreshold(50)
            .waitDurationInOpenState(Duration.ofSeconds(30))
            .permittedNumberOfCallsInHalfOpenState(1)
            .recordException(error -> error instanceof AppException app
                    && app.getErrorCode() == ErrorCode.SERVICE_UNAVAILABLE)
            .build());

    <T> T execute(Supplier<T> request) {
        try {
            return circuit.executeSupplier(request);
        } catch (CallNotPermittedException exception) {
            throw new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE,
                    "Agent planner is temporarily unavailable", AiFailureEvidence.NO_DISPATCH);
        }
    }
}
