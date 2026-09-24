package com.smartcattle.core_service.domain.diagnosis;

/** Port for private temporary and permanent diagnosis-image storage. */
public interface DiagnosisImageStorage extends AutoCloseable {
    StoredImage putTemporary(String objectKey, byte[] bytes, String mediaType);

    void deleteTemporary(String objectKey);

    void deletePermanent(String objectKey);

    void promoteTemporary(String temporaryKey, String permanentKey);

    @Override
    default void close() { }

    record StoredImage(String objectKey, String mediaType, long size) { }
}
