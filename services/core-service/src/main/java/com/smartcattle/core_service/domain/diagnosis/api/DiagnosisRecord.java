package com.smartcattle.core_service.domain.diagnosis.api;

import com.smartcattle.core_service.integration.ai.VisionResult;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Durable, user-confirmed diagnosis snapshot. Storage keys stay inside the server boundary. */
public record DiagnosisRecord(
    UUID id, UUID farmId, UUID cattleId, UUID previewId, UUID createdBy,
    String imageObjectKey, String mediaType, VisionResult result,
    Instant analyzedAt, Instant createdAt
) {
    public DiagnosisRecord {
        Objects.requireNonNull(id);
        Objects.requireNonNull(farmId);
        Objects.requireNonNull(cattleId);
        Objects.requireNonNull(previewId);
        Objects.requireNonNull(createdBy);
        Objects.requireNonNull(imageObjectKey);
        Objects.requireNonNull(mediaType);
        Objects.requireNonNull(result);
        Objects.requireNonNull(analyzedAt);
        Objects.requireNonNull(createdAt);
    }

    public DiagnosisDtos.DiagnosisRecordResponse response() {
        return new DiagnosisDtos.DiagnosisRecordResponse(id, cattleId, previewId, result, analyzedAt, createdAt);
    }
}
