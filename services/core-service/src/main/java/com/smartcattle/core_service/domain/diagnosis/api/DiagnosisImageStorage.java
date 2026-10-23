package com.smartcattle.core_service.domain.diagnosis.api;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.UUID;

/** Port for private temporary and permanent diagnosis-image storage. */
public interface DiagnosisImageStorage extends AutoCloseable {
    StoredImage putTemporary(String objectKey, byte[] bytes, String mediaType);

    void deleteTemporary(String objectKey);

    void deletePermanent(String objectKey);

    void promoteTemporary(String temporaryKey, String permanentKey);

    default OpenedImage openPermanent(UUID farmId, UUID diagnosisId, String objectKey, Duration remaining) {
        throw new DiagnosisStorageException(DiagnosisStorageException.Reason.NOT_CONFIGURED);
    }

    record OpenedImage(InputStream stream, String mediaType, long size) implements AutoCloseable {
        @Override public void close() throws IOException { stream.close(); }
    }

    @Override
    default void close() { }

    record StoredImage(String objectKey, String mediaType, long size) { }
}
