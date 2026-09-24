package com.smartcattle.core_service.domain.diagnosis;

import com.smartcattle.core_service.integration.ai.VisionResult;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import static com.smartcattle.core_service.domain.diagnosis.DiagnosisPreviewException.Reason.*;

/**
 * Immutable, server-owned UC10 preview snapshot. Not an HTTP request DTO or a health record.
 * Transitions must be persisted using a version compare-and-set or a database row lock.
 * Ownership binding here supplements, not replaces, current membership/cattle authorization.
 * Attempt tokens must be server-generated, unique per attempt, and never reused.
 */
public record DiagnosisPreview(
    UUID id, UUID farmId, UUID cattleId, UUID createdBy, VisionResult result,
    String imageSha256, String mediaType, String imageObjectKey, String note, Instant createdAt, Instant expiresAt,
    State state, long version, UUID attemptToken, Instant leaseExpiresAt, UUID diagnosisId
) {
    public enum State { PENDING_SAVE, SAVING, SAVED, EXPIRED }

    public DiagnosisPreview {
        Objects.requireNonNull(id);
        Objects.requireNonNull(farmId);
        Objects.requireNonNull(cattleId);
        Objects.requireNonNull(createdBy);
        Objects.requireNonNull(result);
        Objects.requireNonNull(createdAt);
        Objects.requireNonNull(expiresAt);
        Objects.requireNonNull(state);
        if (!expiresAt.isAfter(createdAt) || version < 0) {
            throw new IllegalArgumentException("Invalid preview lifetime or version");
        }
        if (imageSha256 == null || !imageSha256.matches("[0-9a-f]{64}")
            || !("image/png".equals(mediaType) || "image/jpeg".equals(mediaType))
            || imageObjectKey == null || !imageObjectKey.matches("farms/[0-9a-f-]+/diagnosis-previews/[0-9a-f-]+/[0-9a-f]{64}\\.(png|jpg)")
            || (note != null && note.length() > 1000)) {
            throw new IllegalArgumentException("Invalid preview image metadata or note");
        }
        boolean validState = switch (state) {
            case PENDING_SAVE, EXPIRED -> attemptToken == null && leaseExpiresAt == null && diagnosisId == null;
            case SAVING -> version > 0 && attemptToken != null && leaseExpiresAt != null
                && leaseExpiresAt.isAfter(createdAt) && diagnosisId == null;
            case SAVED -> version > 0 && attemptToken != null && leaseExpiresAt == null && id.equals(diagnosisId);
        };
        if (!validState) throw new IllegalArgumentException("Inconsistent preview state");
    }

    /** Compatibility constructor for lifecycle tests created before storage-key persistence was added. */
    public DiagnosisPreview(UUID id, UUID farmId, UUID cattleId, UUID createdBy, VisionResult result,
                            String imageSha256, String mediaType, String note, Instant createdAt, Instant expiresAt,
                            State state, long version, UUID attemptToken, Instant leaseExpiresAt, UUID diagnosisId) {
        this(id, farmId, cattleId, createdBy, result, imageSha256, mediaType,
            defaultObjectKey(id, imageSha256, mediaType), note, createdAt, expiresAt,
            state, version, attemptToken, leaseExpiresAt, diagnosisId);
    }

    public static DiagnosisPreview create(UUID id, UUID farm, UUID cattle, UUID actor,
                                          VisionResult result, String imageSha256, String mediaType,
                                          String note, Instant now, Duration ttl) {
        positive(ttl);
        return createWithKey(id, farm, cattle, actor, result, imageSha256, mediaType,
            defaultObjectKey(id, imageSha256, mediaType), note, now, ttl);
    }

    public static DiagnosisPreview createWithKey(UUID id, UUID farm, UUID cattle, UUID actor,
                                                 VisionResult result, String imageSha256, String mediaType,
                                                 String imageObjectKey, String note, Instant now, Duration ttl) {
        positive(ttl);
        return new DiagnosisPreview(id, farm, cattle, actor, result, imageSha256, mediaType, imageObjectKey, note,
            now, now.plus(ttl), State.PENDING_SAVE, 0, null, null, null);
    }

    public void authorize(UUID farm, UUID actor) {
        if (!farmId.equals(farm) || !createdBy.equals(actor)) throw new DiagnosisPreviewException(NOT_ACCESSIBLE);
    }

    /** Replaying an existing save never extends a lease or repeats storage work. */
    public DiagnosisPreview reserve(UUID farm, UUID actor, UUID token, Instant now, Duration lease) {
        authorize(farm, actor);
        time(now);
        if (state == State.SAVED) return this;
        Objects.requireNonNull(token);
        positive(lease);
        if (lease.compareTo(Duration.ofMinutes(5)) > 0) throw new IllegalArgumentException("Save lease exceeds five minutes");
        if (state == State.SAVING && now.isBefore(leaseExpiresAt)) {
            if (attemptToken.equals(token)) return this;
            throw new DiagnosisPreviewException(SAVE_IN_PROGRESS);
        }
        if (state == State.EXPIRED || !now.isBefore(expiresAt)) throw new DiagnosisPreviewException(EXPIRED);
        if (state == State.SAVING && attemptToken.equals(token)) throw new DiagnosisPreviewException(STALE_SAVE_ATTEMPT);
        return transition(State.SAVING, token, now.plus(lease), null);
    }

    /** Called only inside the final transaction, together with diagnosis and audit insertion. */
    public DiagnosisPreview complete(UUID token, Instant now) {
        time(now);
        if (state == State.SAVED && attemptToken.equals(token)) return this;
        activeAttempt(token);
        if (!now.isBefore(leaseExpiresAt)) throw new DiagnosisPreviewException(STALE_SAVE_ATTEMPT);
        return transition(State.SAVED, token, null, id);
    }

    /** Never call this for an unknown commit outcome; reload/reconcile that outcome first. */
    public DiagnosisPreview release(UUID token, Instant now) {
        time(now);
        activeAttempt(token);
        return transition(now.isBefore(expiresAt) ? State.PENDING_SAVE : State.EXPIRED, null, null, null);
    }

    /** Logical expiry only. Removing bytes requires a separate, fenced cleanup operation. */
    public DiagnosisPreview expire(Instant now) {
        time(now);
        if (state == State.SAVED || state == State.EXPIRED || now.isBefore(expiresAt)
            || (state == State.SAVING && now.isBefore(leaseExpiresAt))) return this;
        return transition(State.EXPIRED, null, null, null);
    }

    private void activeAttempt(UUID token) {
        if (state != State.SAVING || !attemptToken.equals(token)) throw new DiagnosisPreviewException(STALE_SAVE_ATTEMPT);
    }

    private DiagnosisPreview transition(State next, UUID token, Instant leaseEnd, UUID savedId) {
        return new DiagnosisPreview(id, farmId, cattleId, createdBy, result, imageSha256, mediaType, imageObjectKey, note,
            createdAt, expiresAt, next, Math.incrementExact(version), token, leaseEnd, savedId);
    }

    private void time(Instant now) {
        if (Objects.requireNonNull(now).isBefore(createdAt)) throw new IllegalArgumentException("Time precedes preview creation");
    }

    private static void positive(Duration duration) {
        if (duration == null || duration.isNegative() || duration.isZero()) throw new IllegalArgumentException("Duration must be positive");
    }

    private static String defaultObjectKey(UUID id, String sha256, String mediaType) {
        String extension = "image/jpeg".equals(mediaType) ? "jpg" : "png";
        return "farms/00000000-0000-0000-0000-000000000000/diagnosis-previews/"
            + id + "/" + sha256 + "." + extension;
    }
}
