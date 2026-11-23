package com.smartcattle.core_service.domain.diagnosis.workflow;

import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisDtos;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageStorage;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisPreview;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisPreviewException;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisStorageException;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisPreviewMetrics.Stage;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.config.properties.DiagnosisProperties;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CattleResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Status;
import com.smartcattle.core_service.domain.cattle.repository.CattleRepository;
import com.smartcattle.core_service.domain.cattle.exception.CattleNotFoundException;
import com.smartcattle.core_service.domain.subscription.usage.AiAdmissionHandle;
import com.smartcattle.core_service.domain.subscription.usage.AiRequestFingerprint;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Accepted;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiAdmission;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiRequest;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiResultRef;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Pending;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Replay;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Terminal;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageException;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.VisionClient;
import com.smartcattle.core_service.integration.ai.VisionClientException;
import com.smartcattle.core_service.integration.ai.VisionResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

import static com.smartcattle.core_service.domain.diagnosis.api.DiagnosisStorageException.Reason.INVALID_INPUT;

@Service
@Slf4j
@RequiredArgsConstructor
public class DiagnosisService {
    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
    private static final Duration UPLOAD_INTENT_LEASE = Duration.ofMinutes(5);

    private final TenantAccessPolicy access;
    private final CattleRepository cattle;
    private final VisionClient vision;
    private final DiagnosisImageStorage storage;
    private final DiagnosisPreviewRepository previews;
    private final DiagnosisRecordRepository records;
    private final DiagnosisPersistenceService persistence;
    private final DiagnosisProperties properties;
    private final AiUsageService usage;
    private final Clock aiUsageClock;
    private final DiagnosisPreviewMetrics metrics;

    public DiagnosisDtos.PreviewResponse preview(UUID farm, UUID cattleId, MultipartFile image, String note, String requestKey) {
        try (var timing = metrics.start()) {
            return timing.success(measuredPreview(farm, cattleId, image, note, requestKey, timing));
        }
    }

    private DiagnosisDtos.PreviewResponse measuredPreview(UUID farm, UUID cattleId, MultipartFile image, String note,
                                                         String requestKey, DiagnosisPreviewMetrics.Timing timing) {
        UUID actor = authorize(farm);
        requireActiveCattle(farm, cattleId);
        String mediaType = validateImagePart(image);
        byte[] bytes = readImage(image);
        String digest = sha256(bytes);
        String normalizedNote = normalizeNote(note);
        var admission = timing.measure(Stage.ADMISSION, () -> usage.admit(new AiRequest(farm, actor,
                AiOperationKind.VISION_PREVIEW, cattleId, requestKey,
                AiRequestFingerprint.vision(cattleId, digest, mediaType, normalizedNote))));
        if (admission instanceof Replay replay) {
            timing.path(DiagnosisPreviewMetrics.Path.REPLAY);
            return timing.measure(Stage.REPLAY, () -> replay(farm, actor, cattleId, replay.result()));
        }
        AiAdmissionHandle handle = accepted(admission);
        timing.path(DiagnosisPreviewMetrics.Path.FRESH);
        AiFailureEvidence evidence = AiFailureEvidence.NO_DISPATCH;
        DiagnosisPreview upload = null;
        boolean finalizing = false;
        try {
            if (!timing.measure(Stage.DISPATCH, () -> usage.dispatch(handle))) throw new AppException(ErrorCode.AI_REQUEST_EXPIRED);
            evidence = AiFailureEvidence.UNKNOWN;
            VisionResult result = timing.measure(Stage.AI, () -> vision.diagnose(bytes, mediaType).assessedFresh());
            evidence = AiFailureEvidence.COMPLETE_NO_RESULT;
            UUID previewId = handle.operationId();
            String objectKey = DiagnosisImageObjectKeys.preview(farm, previewId, digest, mediaType);
            upload = DiagnosisPreview.createUploadingWithKey(previewId, farm, cattleId, actor, result,
                    digest, mediaType, objectKey, normalizedNote, aiUsageClock.instant(), properties.previewTtl(), UPLOAD_INTENT_LEASE);
            // This intent commits before PUT; no transaction spans Vision or storage I/O.
            DiagnosisPreview intent = upload;
            timing.run(Stage.DB_INSERT, () -> previews.insert(intent));
            evidence = AiFailureEvidence.UNKNOWN;
            DiagnosisImageStorage.StoredImage stored = timing.measure(Stage.R2_PUT,
                    () -> storage.putTemporary(objectKey, bytes, mediaType));
            if (stored == null || !objectKey.equals(stored.objectKey())) {
                throw new DiagnosisStorageException(DiagnosisStorageException.Reason.UNKNOWN);
            }
            finalizing = true;
            return timing.measure(Stage.DB_FINALIZE,
                    () -> persistence.finalizeMeteredPreview(handle, previewId, aiUsageClock.instant()));
        } catch (RuntimeException error) {
            throw settlePreview(handle, upload, error, evidence, finalizing);
        }
    }

    private DiagnosisDtos.PreviewResponse replay(UUID farm, UUID actor, UUID cattleId, AiResultRef result) {
        if (result == null || result.kind() != AiOperationKind.VISION_PREVIEW || result.resourceId() == null) {
            throw new AppException(ErrorCode.AI_REQUEST_EXPIRED);
        }
        try {
            DiagnosisPreview preview = previews.find(farm, actor, result.resourceId())
                    .orElseThrow(() -> new AppException(ErrorCode.AI_REQUEST_EXPIRED));
            if (!preview.cattleId().equals(cattleId) || !preview.storageReady()
                    || preview.state() == DiagnosisPreview.State.EXPIRED
                    || preview.state() != DiagnosisPreview.State.SAVED && !aiUsageClock.instant().isBefore(preview.expiresAt())) {
                throw new AppException(ErrorCode.AI_REQUEST_EXPIRED);
            }
            if (preview.state() == DiagnosisPreview.State.SAVED && records.find(farm, preview.id()).isEmpty()) {
                throw new AppException(ErrorCode.AI_REQUEST_EXPIRED);
            }
            return new DiagnosisDtos.PreviewResponse(preview.id(), preview.cattleId(), preview.result(),
                    preview.createdAt(), preview.expiresAt(), preview.state() == DiagnosisPreview.State.PENDING_SAVE);
        } catch (DataAccessException error) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    private static AiAdmissionHandle accepted(AiAdmission admission) {
        if (admission instanceof Accepted accepted) return accepted.handle();
        if (admission instanceof Pending pending) throw new AiUsageException(pending.operationId(), pending.deadline());
        if (admission instanceof Terminal terminal) {
            ErrorCode code;
            try { code = ErrorCode.valueOf(terminal.errorCode()); }
            catch (IllegalArgumentException | NullPointerException invalid) { code = ErrorCode.SERVICE_UNAVAILABLE; }
            throw new AppException(code.getHttpStatus().isError() ? code : ErrorCode.SERVICE_UNAVAILABLE);
        }
        throw new AppException(ErrorCode.CONFLICT);
    }

    private AppException settlePreview(AiAdmissionHandle handle, DiagnosisPreview upload, RuntimeException error,
                                        AiFailureEvidence fallback, boolean finalizing) {
        AppException response;
        AiFailureEvidence evidence = fallback;
        if (error instanceof VisionClientException visionError) {
            evidence = visionError.evidence();
            response = mapVision(visionError);
        } else if (error instanceof DiagnosisStorageException storageError) {
            evidence = storageError.safeToRelease() ? AiFailureEvidence.COMPLETE_NO_RESULT : AiFailureEvidence.UNKNOWN;
            response = mapStorage(storageError);
        } else {
            response = error instanceof AppException app ? app : new AppException(ErrorCode.SERVICE_UNAVAILABLE);
            // Business rejections prove no accepted result; a finalization 503 may have lost its commit acknowledgement.
            if (finalizing && response.getErrorCode() != ErrorCode.SERVICE_UNAVAILABLE) evidence = AiFailureEvidence.COMPLETE_NO_RESULT;
        }
        // For an uncertain PUT/commit, retain the durable UPLOADING lease; existing recovery owns cleanup.
        if (upload != null && evidence != AiFailureEvidence.UNKNOWN) markCleanupPending(upload, response);
        try { usage.fail(handle, evidence, response.getErrorCode()); }
        catch (RuntimeException accountingFailure) { log.warn("Could not reconcile Vision failure accounting"); }
        return response;
    }

    public DiagnosisDtos.DiagnosisRecordResponse save(UUID farm, UUID previewId) {
        return save(farm, previewId, false);
    }

    /** held: the scan waits for the owner's review before it is in the cow's record (DiagnosisReviews). */
    public DiagnosisDtos.DiagnosisRecordResponse save(UUID farm, UUID previewId, boolean held) {
        UUID actor = authorize(farm);
        DiagnosisPreview current = previews.find(farm, actor, previewId)
            .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN, "Diagnosis preview is not accessible"));
        requireActiveCattle(farm, current.cattleId());
        if (current.state() == DiagnosisPreview.State.SAVED) {
            return records.find(farm, current.id())
                .orElseThrow(() -> new AppException(ErrorCode.CONFLICT, "Diagnosis history is incomplete"))
                .response();
        }
        if (!current.storageReady()) {
            throw new AppException(ErrorCode.CONFLICT, "Diagnosis preview is not ready to save");
        }

        UUID attempt = UUID.randomUUID();
        DiagnosisPreview saving;
        try {
            saving = current.reserve(farm, actor, attempt, Instant.now(), properties.saveLease());
        } catch (DiagnosisPreviewException ex) {
            throw mapPreview(ex);
        }
        if (saving.state() == DiagnosisPreview.State.SAVED) {
            return records.find(farm, saving.id())
                .orElseThrow(() -> new AppException(ErrorCode.CONFLICT, "Diagnosis history is incomplete"))
                .response();
        }
        if (!previews.compareAndSet(current, saving)) {
            throw new AppException(ErrorCode.CONFLICT, "Another save attempt is already in progress");
        }

        String permanentKey = DiagnosisImageObjectKeys.diagnosis(
            farm, saving.id(), saving.imageSha256(), saving.mediaType());
        try {
            storage.promoteTemporary(saving.imageObjectKey(), permanentKey);
        } catch (DiagnosisStorageException ex) {
            if (ex.safeToRelease()) releaseReservation(saving, attempt);
            throw mapStorage(ex);
        }

        try {
            return persistence.finalizeSave(farm, actor, saving.id(), attempt, permanentKey, Instant.now(), held);
        } catch (DiagnosisPreviewException ex) {
            // A promoted object may already be referenced; leave SAVING for reconciliation on an uncertain outcome.
            throw mapPreview(ex);
        }
    }

    public PageResponse<DiagnosisDtos.DiagnosisRecordResponse> history(UUID farm, UUID cattleId, int page, int size) {
        authorize(farm);
        if (cattleId != null) requireCattleExists(farm, cattleId);
        return records.list(farm, cattleId, page, size);
    }

    private UUID authorize(UUID farm) {
        if (farm == null) throw new AppException(ErrorCode.INVALID_INPUT, "X-Farm-Id is required");
        return access.require(farm, false).getUser().getId();
    }

    private void requireActiveCattle(UUID farm, UUID cattleId) {
        CattleResponse value = requireCattleExists(farm, cattleId);
        if (value.status() != Status.ACTIVE) throw new AppException(ErrorCode.CONFLICT, "Cattle is no longer active");
    }

    private CattleResponse requireCattleExists(UUID farm, UUID cattleId) {
        if (cattleId == null) throw new AppException(ErrorCode.INVALID_INPUT, "cattleId is required");
        try {
            return cattle.get(farm, cattleId);
        } catch (CattleNotFoundException ex) {
            // Do not turn a cross-tenant identifier into an existence oracle.
            throw new AppException(ErrorCode.FORBIDDEN, "Cattle is not accessible");
        }
    }

    private void releaseReservation(DiagnosisPreview saving, UUID attempt) {
        try {
            DiagnosisPreview released = saving.release(attempt, Instant.now());
            previews.compareAndSet(saving, released);
        } catch (RuntimeException ignored) {
            // The reservation remains fenced and is eligible for reconciliation after its lease.
        }
    }

    private void markCleanupPending(DiagnosisPreview preview, RuntimeException originalFailure) {
        try {
            previews.markCleanupPending(preview.farmId(), preview.createdBy(), preview.id(), aiUsageClock.instant());
        } catch (RuntimeException cleanupFailure) {
            if (cleanupFailure != originalFailure) originalFailure.addSuppressed(cleanupFailure);
            log.warn("Diagnosis preview cleanup intent remains in upload recovery state ({})",
                cleanupFailure.getClass().getSimpleName());
        }
    }

    private String validateImagePart(MultipartFile image) {
        if (image == null || image.isEmpty() || image.getSize() > properties.maxImageBytes()) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Image is required and exceeds the allowed size");
        }
        String mediaType = image.getContentType();
        if (!("image/png".equals(mediaType) || "image/jpeg".equals(mediaType))) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Only PNG and JPEG images are supported");
        }
        return mediaType;
    }

    private byte[] readImage(MultipartFile image) {
        try {
            byte[] bytes = image.getBytes();
            if (bytes.length == 0 || bytes.length > properties.maxImageBytes() || !signatureMatches(bytes, image.getContentType())) {
                throw new AppException(ErrorCode.INVALID_INPUT, "Image content does not match its media type");
            }
            return bytes;
        } catch (IOException ex) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Image could not be read");
        }
    }

    private static boolean signatureMatches(byte[] bytes, String mediaType) {
        if ("image/png".equals(mediaType)) {
            if (bytes.length < PNG_SIGNATURE.length) return false;
            for (int i = 0; i < PNG_SIGNATURE.length; i++) if (bytes[i] != PNG_SIGNATURE[i]) return false;
            return true;
        }
        return bytes.length >= 3 && (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xd8 && (bytes[2] & 0xff) == 0xff;
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }

    private static String normalizeNote(String note) {
        if (note == null || note.isBlank()) return null;
        String normalized = note.trim();
        if (normalized.length() > 1000) throw new AppException(ErrorCode.INVALID_INPUT, "Note is too long");
        return normalized;
    }

    private static AppException mapVision(VisionClientException ex) {
        if (ex.reason() == VisionClientException.Reason.IMAGE_OUT_OF_SCOPE) {
            return new AppException(ErrorCode.IMAGE_OUT_OF_SCOPE);
        }
        if (ex.reason() == VisionClientException.Reason.IMAGE_SCOPE_UNCERTAIN) {
            return new AppException(ErrorCode.IMAGE_SCOPE_UNCERTAIN);
        }
        if (ex.reason() == VisionClientException.Reason.INVALID_INPUT) {
            return new AppException(ErrorCode.INVALID_INPUT, "Image is not valid for analysis");
        }
        return new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Image analysis service is temporarily unavailable");
    }

    private static AppException mapStorage(DiagnosisStorageException ex) {
        if (ex.reason() == INVALID_INPUT) return new AppException(ErrorCode.INVALID_INPUT, "Image storage input is invalid");
        return new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Image storage is temporarily unavailable");
    }

    private static AppException mapPreview(DiagnosisPreviewException ex) {
        return switch (ex.reason()) {
            case NOT_ACCESSIBLE -> new AppException(ErrorCode.FORBIDDEN, "Diagnosis preview is not accessible");
            case EXPIRED -> new AppException(ErrorCode.CONFLICT, "Diagnosis preview has expired");
            case SAVE_IN_PROGRESS -> new AppException(ErrorCode.CONFLICT, "Another save attempt is in progress");
            case STALE_SAVE_ATTEMPT -> new AppException(ErrorCode.CONFLICT, "Diagnosis save attempt is no longer valid");
        };
    }
}
