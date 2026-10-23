package com.smartcattle.core_service.domain.diagnosis.api;

/** Internal lifecycle failures. Public API mapping belongs to the application boundary. */
public final class DiagnosisPreviewException extends RuntimeException {
    public enum Reason { NOT_ACCESSIBLE, EXPIRED, SAVE_IN_PROGRESS, STALE_SAVE_ATTEMPT }

    private final Reason reason;

    public DiagnosisPreviewException(Reason reason) {
        super("Diagnosis preview: " + reason.name());
        this.reason = reason;
    }

    public Reason reason() { return reason; }
}
