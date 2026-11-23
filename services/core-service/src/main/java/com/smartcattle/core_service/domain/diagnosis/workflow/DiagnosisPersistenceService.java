package com.smartcattle.core_service.domain.diagnosis.workflow;

import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisDtos;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisPreview;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisRecord;
import com.smartcattle.core_service.domain.diagnosis.cleanup.DiagnosisImageCleanupRepository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.api.MembershipSessionAccess;
import com.smartcattle.core_service.domain.subscription.usage.AiAdmissionHandle;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiCompletion;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiMeter;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiResultRef;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DiagnosisPersistenceService {
    private final DiagnosisPersistenceQueryRepository queries;
    private final DiagnosisPreviewRepository previews;
    private final DiagnosisRecordRepository records;
    private final DiagnosisImageCleanupRepository cleanupTasks;
    private final AiUsageService usage;
    private final Clock aiUsageClock;
    private final MembershipSessionAccess membershipSessions;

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
            boolean active = queries.lockActiveCattleForMeteredPreview(handle.farmId(), preview.cattleId());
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
        return finalizeSave(farm, actor, previewId, attemptToken, permanentKey, now, false);
    }

    /** held: the record is kept out of the cow's history until the owner accepts it. */
    @Transactional
    public DiagnosisDtos.DiagnosisRecordResponse finalizeSave(UUID farm, UUID actor, UUID previewId,
                                                              UUID attemptToken, String permanentKey, Instant now,
                                                              boolean held) {
        if (farm == null || actor == null) throw new AppException(ErrorCode.FORBIDDEN);
        // Same farm-first order as tenant commands/account administration. SHARE also blocks
        // non-key status updates; KEY SHARE would not protect enabled/membership status.
        if (!queries.lockFarm(farm)
                || !queries.lockActor(actor)
                || !queries.lockMembership(farm, actor)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        // Fresh SQL after all lock waits, not an in-flight principal or cached JPA membership.
        boolean allowed = queries.hasActiveMembership(farm, actor);
        if (!allowed) throw new AppException(ErrorCode.FORBIDDEN);
        membershipSessions.require(farm, actor);
        DiagnosisPreview preview = previews.findForUpdate(farm, actor, previewId)
            .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN, "Diagnosis preview is not accessible"));
        if (preview.state() == DiagnosisPreview.State.SAVED) {
            return records.find(farm, preview.id())
                .orElseThrow(() -> new AppException(ErrorCode.CONFLICT, "Diagnosis history is incomplete"))
                .response();
        }
        boolean active = queries.lockActiveCattle(farm, preview.cattleId());
        if (!active) throw new AppException(ErrorCode.CONFLICT, "Cattle is no longer active");

        // A caller timestamp can predate any of the authority/preview/cattle lock waits.
        Instant finalizedAt = aiUsageClock.instant();
        DiagnosisPreview saved = preview.complete(attemptToken, finalizedAt);
        DiagnosisRecord record = held
            ? records.insert(farm, saved, permanentKey, saved.createdAt(), finalizedAt, "PENDING")
            : records.insert(farm, saved, permanentKey, saved.createdAt(), finalizedAt);
        cleanupTasks.enqueueAfterSuccessfulSave(preview.imageObjectKey(), finalizedAt);
        if (!previews.compareAndSet(preview, saved)) {
            throw new AppException(ErrorCode.CONFLICT, "Diagnosis preview changed; retry the save");
        }
        return record.response();
    }
}
