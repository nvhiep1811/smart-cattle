package com.smartcattle.core_service.integration.ai;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.util.Objects;

/** Sanitized adapter evidence: no provider body, request, credentials or cause. */
public class AiProviderFailure extends AppException {
    public static final int MAX_RETRY_AFTER_SECONDS = 300;
    private final AiFailureEvidence evidence;
    private final Integer retryAfterSeconds;

    public AiProviderFailure(ErrorCode code, AiFailureEvidence evidence) {
        this(code, evidence, null);
    }

    public AiProviderFailure(ErrorCode code, AiFailureEvidence evidence, Integer retryAfterSeconds) {
        super(code);
        this.evidence = Objects.requireNonNull(evidence);
        this.retryAfterSeconds = sanitizeRetryAfter(code, retryAfterSeconds);
    }

    public AiProviderFailure(ErrorCode code, String safeMessage, AiFailureEvidence evidence) {
        this(code, safeMessage, evidence, null);
    }

    public AiProviderFailure(ErrorCode code, String safeMessage, AiFailureEvidence evidence, Integer retryAfterSeconds) {
        super(code, safeMessage);
        this.evidence = Objects.requireNonNull(evidence);
        this.retryAfterSeconds = sanitizeRetryAfter(code, retryAfterSeconds);
    }

    public AiFailureEvidence evidence() { return evidence; }

    public Integer retryAfterSeconds() { return retryAfterSeconds; }

    public static Integer clampRetryAfter(Integer seconds) {
        if (seconds == null || seconds < 1) return null;
        return Math.min(seconds, MAX_RETRY_AFTER_SECONDS);
    }

    private static Integer sanitizeRetryAfter(ErrorCode code, Integer seconds) {
        if (code != ErrorCode.AI_PROVIDER_RATE_LIMITED && code != ErrorCode.AI_PROVIDER_CIRCUIT_OPEN) {
            return null;
        }
        return clampRetryAfter(seconds);
    }
}
