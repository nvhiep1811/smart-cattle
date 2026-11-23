package com.smartcattle.core_service.domain.diagnosis.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * A worker's skin scan sent to the owner ("Gửi chủ trại duyệt"): saved with its image but held out of the cow's record
 * until the owner decides on the work it was handed in with (operations owns that work and its review).
 */
public interface DiagnosisReviews {
    /** Saves the caller's preview as a held scan; a preview saved before answers as it stands. */
    Held saveHeld(UUID farm, UUID previewId);

    /** Ties a held scan to the work it is handed in with. */
    void attach(UUID farm, UUID scan, UUID task);

    /** The owner's decision on the work: its held scans enter the cow's record, or are refused for good. */
    void decide(UUID farm, UUID task, boolean accepted);

    /** Every scan handed in with the work, in the order they were taken. */
    java.util.List<Held> allForTask(UUID farm, UUID task);

    /** What the AI saw on the caller's own unsaved preview, to triage readings before they are sent. */
    Optional<Seen> preview(UUID farm, UUID actor, UUID previewId);

    /** A preview's cow, label (LSD, HEALTHY) and confidence (0–100). */
    record Seen(UUID cattleId, String label, BigDecimal confidence) {}

    /** state: PENDING (held), ACCEPTED (in the cow's record) or REJECTED. */
    record Held(UUID id, UUID cattleId, String state, UUID taskId, String label, String diseaseName,
                BigDecimal confidence, Instant analyzedAt) {}
}
