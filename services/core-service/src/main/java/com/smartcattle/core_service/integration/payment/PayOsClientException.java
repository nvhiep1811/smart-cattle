package com.smartcattle.core_service.integration.payment;

/** UNKNOWN_OUTCOME must be reconciled before any new create attempt. Never carries upstream bodies or keys. */
public final class PayOsClientException extends RuntimeException {
    public enum Reason { DISABLED, INVALID_INPUT, UNAVAILABLE, UNKNOWN_OUTCOME }
    private final Reason reason;

    public PayOsClientException(Reason reason) {
        super("payOS transport: " + reason.name());
        this.reason = reason;
    }

    public Reason reason() { return reason; }
}
