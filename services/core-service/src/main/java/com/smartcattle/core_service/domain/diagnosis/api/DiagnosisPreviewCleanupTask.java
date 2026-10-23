package com.smartcattle.core_service.domain.diagnosis.api;

import java.time.Instant;
import java.util.UUID;

/** Bounded projection for temporary and permanent image objects covered by a preview cleanup intent. */
public record DiagnosisPreviewCleanupTask(
    UUID previewId,
    UUID farmId,
    String objectKey,
    long version,
    int attemptCount,
    DiagnosisPreview.StorageState storageState,
    DiagnosisPreview.State previewState,
    Instant leaseExpiresAt,
    UUID attemptToken,
    String permanentObjectKey
) { }
