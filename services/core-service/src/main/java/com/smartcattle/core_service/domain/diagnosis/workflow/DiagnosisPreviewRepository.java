package com.smartcattle.core_service.domain.diagnosis.workflow;

import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisPreview;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisPreviewCleanupTask;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.integration.ai.VisionResult;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence for server-owned previews, not a public authorization boundary.
 * Current membership and cattle state must be checked by the application service.
 * Final save must join the same transaction as permanent history and audit insertion.
 */
@Repository
@RequiredArgsConstructor
public class DiagnosisPreviewRepository {
    private static final Duration SAVE_RECONCILIATION_GRACE = Duration.ofMinutes(3);

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public void insert(DiagnosisPreview preview) {
        if (preview.state() != DiagnosisPreview.State.PENDING_SAVE || preview.version() != 0) {
            throw new IllegalArgumentException("Only a new pending preview may be inserted");
        }
        jdbc.update("""
            INSERT INTO diagnosis_previews(id,farm_id,cattle_id,created_by,result,image_sha256,media_type,note,
                image_object_key,created_at,expires_at,state,version,storage_state,storage_lease_expires_at,
                next_cleanup_at,cleanup_attempt_count)
            VALUES (?,?,?,?,?::jsonb,?,?,?,?,?,?,'PENDING_SAVE',0,?,?,?,?)
            """, preview.id(), preview.farmId(), preview.cattleId(), preview.createdBy(), encode(preview.result()),
            preview.imageSha256(), preview.mediaType(), preview.note(), preview.imageObjectKey(),
            timestamp(preview.createdAt()), timestamp(preview.expiresAt()), preview.storageState().name(),
            timestamp(preview.storageLeaseExpiresAt()), timestamp(preview.nextCleanupAt()), preview.cleanupAttemptCount());
    }

    public boolean markStorageReady(DiagnosisPreview before, Instant now) {
        if (before.storageState() != DiagnosisPreview.StorageState.UPLOADING) {
            throw new IllegalArgumentException("Only an uploading preview intent can become ready");
        }
        DiagnosisPreview ready = before.storageReady(now);
        return jdbc.update("""
            UPDATE diagnosis_previews SET storage_state=?,storage_lease_expires_at=NULL,next_cleanup_at=?,
                cleanup_attempt_count=?,version=?
            WHERE id=? AND farm_id=? AND created_by=? AND version=? AND state='PENDING_SAVE'
                AND storage_state='UPLOADING' AND storage_lease_expires_at>?
            """, ready.storageState().name(), timestamp(ready.nextCleanupAt()), ready.cleanupAttemptCount(),
            ready.version(), before.id(), before.farmId(), before.createdBy(), before.version(), timestamp(now)) == 1;
    }

    /** A failed upload may be queued; accepted READY/history must never be invalidated by an error catch. */
    public boolean markCleanupPending(UUID farm, UUID actor, UUID previewId, Instant now) {
        return jdbc.update("""
            UPDATE diagnosis_previews
            SET storage_state='CLEANUP_PENDING',storage_lease_expires_at=NULL,next_cleanup_at=?,version=version+1
            WHERE id=? AND farm_id=? AND created_by=? AND state IN ('PENDING_SAVE','EXPIRED')
                AND storage_state IN ('UPLOADING','CLEANUP_PENDING')
            """, timestamp(now), previewId, farm, actor) == 1;
    }

    public List<DiagnosisPreviewCleanupTask> findDueForCleanup(Instant now, int limit) {
        if (limit <= 0) throw new IllegalArgumentException("Cleanup task limit must be positive");
        return jdbc.query("""
            SELECT p.id,p.farm_id,p.image_object_key,p.version,p.cleanup_attempt_count,p.storage_state,p.state,
                p.lease_expires_at,p.attempt_token,p.image_sha256,p.media_type
            FROM diagnosis_previews p
            WHERE (
                (p.state IN ('PENDING_SAVE','EXPIRED') AND p.next_cleanup_at<=?
                    AND (p.storage_state='CLEANUP_PENDING'
                        OR (p.storage_state='UPLOADING' AND p.storage_lease_expires_at<=?)
                        OR (p.storage_state='READY' AND p.expires_at<=?)))
                OR (p.state='SAVING' AND p.storage_state='READY' AND p.lease_expires_at<=?)
            )
                AND NOT EXISTS (SELECT 1 FROM diagnosis_records r
                    WHERE r.farm_id=p.farm_id AND r.preview_id=p.id)
            ORDER BY CASE WHEN p.state='SAVING' THEN p.lease_expires_at ELSE p.next_cleanup_at END,p.id
            LIMIT ?
            """, (row, index) -> {
                UUID farmId = row.getObject("farm_id", UUID.class);
                UUID previewId = row.getObject("id", UUID.class);
                return new DiagnosisPreviewCleanupTask(previewId, farmId, row.getString("image_object_key"),
                    row.getLong("version"), row.getInt("cleanup_attempt_count"),
                    DiagnosisPreview.StorageState.valueOf(row.getString("storage_state")),
                    DiagnosisPreview.State.valueOf(row.getString("state")),
                    instant(row.getTimestamp("lease_expires_at")), row.getObject("attempt_token", UUID.class),
                    DiagnosisImageObjectKeys.diagnosis(farmId, previewId, row.getString("image_sha256"),
                        row.getString("media_type")));
            }, timestamp(now), timestamp(now), timestamp(now),
            timestamp(now.minus(SAVE_RECONCILIATION_GRACE)), limit);
    }

    /** Claims/fences an expiring preview before the worker makes the R2 request. */
    public boolean claimCleanup(DiagnosisPreviewCleanupTask task, Instant now, Instant leaseUntil) {
        return jdbc.update("""
            UPDATE diagnosis_previews SET
                state=CASE WHEN state='SAVING' THEN 'EXPIRED' ELSE state END,
                attempt_token=NULL,lease_expires_at=NULL,storage_state='CLEANUP_PENDING',
                storage_lease_expires_at=NULL,next_cleanup_at=?,version=version+1
            WHERE id=? AND farm_id=? AND image_object_key=? AND version=? AND state=? AND storage_state=?
                AND attempt_token IS NOT DISTINCT FROM ? AND lease_expires_at IS NOT DISTINCT FROM ?
                AND NOT EXISTS (SELECT 1 FROM diagnosis_records r
                    WHERE r.farm_id=diagnosis_previews.farm_id AND r.preview_id=diagnosis_previews.id)
                AND (
                    (state IN ('PENDING_SAVE','EXPIRED') AND next_cleanup_at<=?
                        AND (storage_state='CLEANUP_PENDING'
                            OR (storage_state='UPLOADING' AND storage_lease_expires_at<=?)
                            OR (storage_state='READY' AND expires_at<=?)))
                    OR (state='SAVING' AND storage_state='READY' AND lease_expires_at<=?)
                )
            """, timestamp(leaseUntil), task.previewId(), task.farmId(), task.objectKey(), task.version(),
            task.previewState().name(), task.storageState().name(), task.attemptToken(),
            timestamp(task.leaseExpiresAt()), timestamp(now), timestamp(now), timestamp(now),
            timestamp(now.minus(SAVE_RECONCILIATION_GRACE))) == 1;
    }

    public int deferCleanup(UUID previewId, Instant nextAttemptAt) {
        return jdbc.update("""
            UPDATE diagnosis_previews
            SET cleanup_attempt_count=cleanup_attempt_count+1,next_cleanup_at=?,version=version+1
            WHERE id=? AND storage_state='CLEANUP_PENDING' AND state IN ('PENDING_SAVE','EXPIRED')
            """, timestamp(nextAttemptAt), previewId);
    }

    /** The row is deleted only after its temporary object was confirmed deleted. */
    public int deleteAfterCleanup(UUID previewId) {
        return jdbc.update("""
            DELETE FROM diagnosis_previews
            WHERE id=? AND storage_state='CLEANUP_PENDING' AND state IN ('PENDING_SAVE','EXPIRED')
                AND NOT EXISTS (SELECT 1 FROM diagnosis_records r
                    WHERE r.farm_id=diagnosis_previews.farm_id AND r.preview_id=diagnosis_previews.id)
            """, previewId);
    }

    public Optional<DiagnosisPreview> find(UUID farm, UUID actor, UUID id) {
        return jdbc.query("SELECT * FROM diagnosis_previews WHERE farm_id=? AND created_by=? AND id=?",
            (row, index) -> read(row), farm, actor, id).stream().findFirst();
    }

    public Optional<DiagnosisPreview> findForUpdate(UUID farm, UUID actor, UUID id) {
        return jdbc.query("SELECT * FROM diagnosis_previews WHERE farm_id=? AND created_by=? AND id=? FOR UPDATE",
            (row, index) -> read(row), farm, actor, id).stream().findFirst();
    }

    /** A false result means a concurrent transition won; reload before doing further work. */
    public boolean compareAndSet(DiagnosisPreview before, DiagnosisPreview after) {
        if (!sameSnapshot(before, after) || !allowedTransition(before, after)
            || after.version() != Math.incrementExact(before.version())) {
            throw new IllegalArgumentException("Transition must preserve snapshot and increment version once");
        }
        return jdbc.update("""
            UPDATE diagnosis_previews SET state=?,version=?,attempt_token=?,lease_expires_at=?,diagnosis_id=?
            WHERE id=? AND farm_id=? AND created_by=? AND version=? AND state=?
                AND attempt_token IS NOT DISTINCT FROM ? AND storage_state=?
            """, after.state().name(), after.version(), after.attemptToken(), timestamp(after.leaseExpiresAt()),
            after.diagnosisId(), before.id(), before.farmId(), before.createdBy(), before.version(),
            before.state().name(), before.attemptToken(), before.storageState().name()) == 1;
    }

    private static boolean allowedTransition(DiagnosisPreview before, DiagnosisPreview after) {
        return switch (before.state()) {
            case SAVED, EXPIRED -> false;
            case PENDING_SAVE -> after.state() == DiagnosisPreview.State.SAVING
                || after.state() == DiagnosisPreview.State.EXPIRED;
            case SAVING -> switch (after.state()) {
                case PENDING_SAVE, EXPIRED -> true;
                case SAVED -> before.attemptToken().equals(after.attemptToken());
                case SAVING -> !before.attemptToken().equals(after.attemptToken());
            };
        };
    }

    private static boolean sameSnapshot(DiagnosisPreview a, DiagnosisPreview b) {
        return a.id().equals(b.id()) && a.farmId().equals(b.farmId()) && a.cattleId().equals(b.cattleId())
            && a.createdBy().equals(b.createdBy()) && a.result().equals(b.result())
            && a.imageSha256().equals(b.imageSha256()) && a.mediaType().equals(b.mediaType())
            && a.imageObjectKey().equals(b.imageObjectKey())
            && Objects.equals(a.note(), b.note()) && a.createdAt().equals(b.createdAt()) && a.expiresAt().equals(b.expiresAt())
            && a.storageState() == b.storageState()
            && Objects.equals(a.storageLeaseExpiresAt(), b.storageLeaseExpiresAt())
            && a.nextCleanupAt().equals(b.nextCleanupAt()) && a.cleanupAttemptCount() == b.cleanupAttemptCount();
    }

    private DiagnosisPreview read(ResultSet row) throws SQLException {
        try {
            return new DiagnosisPreview(row.getObject("id", UUID.class), row.getObject("farm_id", UUID.class),
                row.getObject("cattle_id", UUID.class), row.getObject("created_by", UUID.class),
                json.readValue(row.getString("result"), VisionResult.class), row.getString("image_sha256"),
                row.getString("media_type"), row.getString("image_object_key"), row.getString("note"), row.getTimestamp("created_at").toInstant(),
                row.getTimestamp("expires_at").toInstant(), DiagnosisPreview.State.valueOf(row.getString("state")),
                row.getLong("version"), row.getObject("attempt_token", UUID.class),
                instant(row.getTimestamp("lease_expires_at")), row.getObject("diagnosis_id", UUID.class),
                DiagnosisPreview.StorageState.valueOf(row.getString("storage_state")),
                instant(row.getTimestamp("storage_lease_expires_at")), instant(row.getTimestamp("next_cleanup_at")),
                row.getInt("cleanup_attempt_count"));
        } catch (JsonProcessingException | IllegalArgumentException e) {
            // No image/result payload or unsafe cause text in the outward exception.
            throw new DataRetrievalFailureException("Invalid stored diagnosis preview");
        }
    }

    private String encode(VisionResult result) {
        try { return json.writeValueAsString(result); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Cannot encode diagnosis preview"); }
    }

    private static Timestamp timestamp(Instant value) { return value == null ? null : Timestamp.from(value); }
    private static Instant instant(Timestamp value) { return value == null ? null : value.toInstant(); }
}
