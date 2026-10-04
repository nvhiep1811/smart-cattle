package com.smartcattle.core_service.domain.diagnosis;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.usage.AiAdmissionHandle;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiCompletion;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiMeter;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiResultRef;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DiagnosisPersistenceService {
    private final JdbcTemplate jdbc;
    private final DiagnosisPreviewRepository previews;
    private final DiagnosisRecordRepository records;
    private final DiagnosisImageCleanupRepository cleanupTasks;
    private final AiUsageService usage;
    private final Clock aiUsageClock;

    /** SQL-only boundary joining READY and monthly usage, never storage I/O. */
    public DiagnosisDtos.PreviewResponse finalizeMeteredPreview(AiAdmissionHandle handle, UUID previewId, Instant now) {
        if (handle == null || now == null || previewId == null) throw new AppException(ErrorCode.INVALID_INPUT);
        // One server-owned identity binds the upload intent to this admitted operation.
        if (handle.meter() != AiMeter.VISION || !handle.operationId().equals(previewId)) {
            throw new AppException(ErrorCode.CONFLICT);
        }
        return usage.complete(handle, () -> {
            DiagnosisPreview preview = previews.findForUpdate(handle.farmId(), handle.actorId(), previewId)
                    .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
            // The ledger holds farm/bucket/operation locks first; business locks follow them.
            boolean active = !jdbc.queryForList("""
                    SELECT id FROM cattle WHERE farm_id=? AND id=? AND status='ACTIVE' AND deleted_at IS NULL
                    FOR SHARE
                    """, UUID.class, handle.farmId(), preview.cattleId()).isEmpty();
            if (!active) throw new AppException(ErrorCode.CONFLICT, "Cattle is no longer active");
            // Re-read time after acquiring SQL locks; the caller's timestamp may predate a lock wait.
            Instant finalizedAt = aiUsageClock.instant();
            if (!finalizedAt.isBefore(preview.expiresAt()) || preview.storageState() != DiagnosisPreview.StorageState.UPLOADING
                    || preview.state() != DiagnosisPreview.State.PENDING_SAVE
                    || !finalizedAt.isBefore(preview.storageLeaseExpiresAt())) {
                throw new AppException(ErrorCode.CONFLICT, "Diagnosis upload intent is no longer active");
            }
            if (!previews.markStorageReady(preview, finalizedAt)) throw new AppException(ErrorCode.CONFLICT);
            return new AiCompletion<>(new DiagnosisDtos.PreviewResponse(preview.id(), preview.cattleId(),
                    preview.result(), preview.createdAt(), preview.expiresAt(), true),
                    new AiResultRef(AiOperationKind.VISION_PREVIEW, preview.id(), null, null, null));
        });
    }

    /**
     * Network-free transaction. Lock order: farm, actor, membership, preview, cattle.
     * Revocation committed before these authority locks wins; otherwise the admitted save may commit.
     * Keep authority locks until history + SAVED commit, including on idempotent replay.
     */
    @Transactional
    public DiagnosisDtos.DiagnosisRecordResponse finalizeSave(UUID farm, UUID actor, UUID previewId,
                                                              UUID attemptToken, String permanentKey, Instant now) {
        if (farm == null || actor == null) throw new AppException(ErrorCode.FORBIDDEN);
        // Same farm-first order as tenant commands/account administration. SHARE also blocks
        // non-key status updates; KEY SHARE would not protect enabled/membership status.
        if (jdbc.queryForList("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farm).isEmpty()
                || jdbc.queryForList("SELECT id FROM users WHERE id=? FOR SHARE", UUID.class, actor).isEmpty()
                || jdbc.queryForList("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=? FOR SHARE",
                    UUID.class, farm, actor).isEmpty()) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        // Fresh SQL after all lock waits, not an in-flight principal or cached JPA membership.
        boolean allowed = Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM farm_memberships m JOIN farms f ON f.id=m.farm_id
                JOIN users u ON u.id=m.user_id
                WHERE m.farm_id=? AND m.user_id=? AND m.status='ACTIVE' AND f.status='ACTIVE' AND u.enabled=true)
            """, Boolean.class, farm, actor));
        if (!allowed) throw new AppException(ErrorCode.FORBIDDEN);
        DiagnosisPreview preview = previews.findForUpdate(farm, actor, previewId)
            .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN, "Diagnosis preview is not accessible"));
        if (preview.state() == DiagnosisPreview.State.SAVED) {
            return records.find(farm, preview.id())
                .orElseThrow(() -> new AppException(ErrorCode.CONFLICT, "Diagnosis history is incomplete"))
                .response();
        }
        boolean active = !jdbc.queryForList("""
            SELECT id FROM cattle WHERE farm_id=? AND id=? AND status='ACTIVE' AND deleted_at IS NULL FOR SHARE
            """, UUID.class, farm, preview.cattleId()).isEmpty();
        if (!active) throw new AppException(ErrorCode.CONFLICT, "Cattle is no longer active");

        DiagnosisPreview saved = preview.complete(attemptToken, now);
        DiagnosisRecord record = records.insert(farm, saved, permanentKey, saved.createdAt(), now);
        cleanupTasks.enqueueAfterSuccessfulSave(preview.imageObjectKey(), now);
        if (!previews.compareAndSet(preview, saved)) {
            throw new AppException(ErrorCode.CONFLICT, "Diagnosis preview changed; retry the save");
        }
        return record.response();
    }
}
