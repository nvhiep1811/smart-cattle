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
        super(kind == FailureKind.INVALID_INPUT ? ErrorCode.INVALID_INPUT : ErrorCode.SERVICE_UNAVAILABLE,
                "AI provider attempt unavailable", evidence);
        this.kind = Objects.requireNonNull(kind);
    }
    public FailureKind kind() { return kind; }
}
