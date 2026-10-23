package com.smartcattle.core_service.domain.diagnosis.workflow;

import java.util.UUID;

/** Builds deterministic, server-owned R2 object keys for diagnosis images. */
final class DiagnosisImageObjectKeys {
    private DiagnosisImageObjectKeys() { }

    static String preview(UUID farmId, UUID previewId, String digest, String mediaType) {
        return key(farmId, "diagnosis-previews", previewId, digest, mediaType);
    }

    static String diagnosis(UUID farmId, UUID previewId, String digest, String mediaType) {
        return key(farmId, "diagnoses", previewId, digest, mediaType);
    }

    private static String key(UUID farmId, String namespace, UUID previewId, String digest, String mediaType) {
        return "farms/" + farmId + "/" + namespace + "/" + previewId + "/" + digest
            + ("image/jpeg".equals(mediaType) ? ".jpg" : ".png");
    }
}
