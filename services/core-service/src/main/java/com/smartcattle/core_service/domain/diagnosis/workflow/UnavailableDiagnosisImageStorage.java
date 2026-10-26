package com.smartcattle.core_service.domain.diagnosis.workflow;

import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageStorage;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisStorageException;

import java.time.Duration;
import java.util.UUID;

/** Safe fallback for local development when R2 is intentionally not configured. */
public final class UnavailableDiagnosisImageStorage implements DiagnosisImageStorage {
    @Override public OpenedImage openPermanent(UUID farmId,UUID diagnosisId,String objectKey,Duration remaining) {
        throw new DiagnosisStorageException(DiagnosisStorageException.Reason.NOT_CONFIGURED);
    }
    @Override
    public StoredImage putTemporary(String objectKey, byte[] bytes, String mediaType) {
        throw new DiagnosisStorageException(DiagnosisStorageException.Reason.NOT_CONFIGURED);
    }

    @Override
    public void deleteTemporary(String objectKey) {
        throw new DiagnosisStorageException(DiagnosisStorageException.Reason.NOT_CONFIGURED);
    }

    @Override
    public void deletePermanent(String objectKey) {
        throw new DiagnosisStorageException(DiagnosisStorageException.Reason.NOT_CONFIGURED);
    }

    @Override
    public void promoteTemporary(String temporaryKey, String permanentKey) {
        throw new DiagnosisStorageException(DiagnosisStorageException.Reason.NOT_CONFIGURED);
    }
}
