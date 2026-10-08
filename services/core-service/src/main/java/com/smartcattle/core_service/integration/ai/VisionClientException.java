package com.smartcattle.core_service.integration.ai;

import java.util.Objects;

/** Intentionally carries neither raw upstream text nor a potentially sensitive cause. */
public final class VisionClientException extends RuntimeException {
    public enum Reason {
        NOT_CONFIGURED, INVALID_INPUT, UPSTREAM_AUTH_FAILED, MODEL_NOT_READY,
        UPSTREAM_NOT_CONFIGURED, BUSY, TIMEOUT, UNAVAILABLE, INVALID_RESPONSE, CIRCUIT_OPEN,
        IMAGE_OUT_OF_SCOPE, IMAGE_SCOPE_UNCERTAIN, INPUT_GATE_NOT_READY
    }
    private final Reason reason;
    private final AiFailureEvidence evidence;

    public VisionClientException(Reason reason) {
        this(reason, AiFailureEvidence.UNKNOWN);
    }

    public VisionClientException(Reason reason, AiFailureEvidence evidence) {
        super("Vision request failed: " + reason.name());
        this.reason = reason;
        this.evidence = Objects.requireNonNull(evidence);
    }

    public Reason reason() { return reason; }
    public AiFailureEvidence evidence() { return evidence; }
}
