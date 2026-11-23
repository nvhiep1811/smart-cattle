package com.smartcattle.core_service.domain.diagnosis.api;

/** Sanitized storage failure; raw provider messages and credentials never cross the boundary. */
public final class DiagnosisStorageException extends RuntimeException {
    public enum Reason { NOT_CONFIGURED, INVALID_INPUT, KNOWN_FAILURE, TIMEOUT, UNKNOWN }

    private final Reason reason;

    public DiagnosisStorageException(Reason reason) {
        super("Diagnosis image storage failed: " + reason.name());
        this.reason = reason;
    }

    public DiagnosisStorageException(Reason reason, Throwable cause) {
        super("Diagnosis image storage failed: " + reason.name(), cause);
        this.reason = reason;
    }

    public Reason reason() { return reason; }

    /** A reservation may be released only when the requested storage operation definitely did not succeed. */
    public boolean safeToRelease() {
        return reason == Reason.INVALID_INPUT || reason == Reason.KNOWN_FAILURE || reason == Reason.NOT_CONFIGURED;
    }
}
