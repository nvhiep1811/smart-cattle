package com.smartcattle.core_service.domain.diagnosis.api;

import com.smartcattle.core_service.integration.ai.VisionResult;

import java.time.Instant;
import java.util.UUID;

public final class DiagnosisDtos {
    private DiagnosisDtos() { }

    public record PreviewResponse(UUID id, UUID cattleId, VisionResult result,
                                  Instant createdAt, Instant expiresAt, boolean canSave) { }

    public record DiagnosisRecordResponse(UUID id, UUID cattleId, UUID previewId,
                                          VisionResult result, Instant analyzedAt, Instant createdAt, String imagePath) {
        public DiagnosisRecordResponse(UUID id, UUID cattleId, UUID previewId,VisionResult result,Instant analyzedAt,Instant createdAt) {
            this(id,cattleId,previewId,result,analyzedAt,createdAt,"/api/v1/diagnoses/"+id+"/image");
        }
    }
}
