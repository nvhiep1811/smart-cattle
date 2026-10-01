package com.smartcattle.core_service.integration.ai;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.util.Objects;

/** Sanitized adapter evidence: no provider body, request, credentials or cause. */
public class AiProviderFailure extends AppException {
    private final AiFailureEvidence evidence;
    public AiProviderFailure(ErrorCode code, AiFailureEvidence evidence) {
        super(code);
        this.evidence = Objects.requireNonNull(evidence);
    }
    public AiProviderFailure(ErrorCode code, String safeMessage, AiFailureEvidence evidence) {
        super(code, safeMessage);
        this.evidence = Objects.requireNonNull(evidence);
    }
    public AiFailureEvidence evidence() { return evidence; }
}
