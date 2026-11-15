package com.smartcattle.core_service.integration.ai.gateway;

import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.FailureKind;
import java.util.Objects;

/** Sanitized classification. Never retain SDK exception, body, key, prompt or headers. */
public final class GatewayAttemptFailure extends AiProviderFailure {
    private final FailureKind kind;

    public GatewayAttemptFailure(FailureKind kind, AiFailureEvidence evidence) {
        this(kind, evidence, null);
    }

    public GatewayAttemptFailure(FailureKind kind, AiFailureEvidence evidence, Integer retryAfterSeconds) {
        super(errorCodeFor(Objects.requireNonNull(kind)), "AI provider attempt unavailable", evidence, retryAfterSeconds);
        this.kind = kind;
    }

    public FailureKind kind() { return kind; }

    public static ErrorCode errorCodeFor(FailureKind kind) {
        return switch (Objects.requireNonNull(kind)) {
            case INVALID_INPUT -> ErrorCode.INVALID_INPUT;
            case RATE_LIMIT -> ErrorCode.AI_PROVIDER_RATE_LIMITED;
            case CIRCUIT -> ErrorCode.AI_PROVIDER_CIRCUIT_OPEN;
            default -> ErrorCode.SERVICE_UNAVAILABLE;
        };
    }
}
