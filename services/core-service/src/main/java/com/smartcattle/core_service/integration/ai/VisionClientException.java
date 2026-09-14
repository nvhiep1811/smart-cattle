package com.smartcattle.core_service.integration.ai;

/** Intentionally carries neither raw upstream text nor a potentially sensitive cause. */
public final class VisionClientException extends RuntimeException {
    public enum Reason {
        NOT_CONFIGURED, INVALID_INPUT, UPSTREAM_AUTH_FAILED, MODEL_NOT_READY,
        UPSTREAM_NOT_CONFIGURED, BUSY, TIMEOUT, UNAVAILABLE, INVALID_RESPONSE, CIRCUIT_OPEN
    }
    private final Reason reason;

    public VisionClientException(Reason reason) {
        super("Vision request failed: " + reason.name());
        this.reason = reason;
    }

    public Reason reason() { return reason; }
}
