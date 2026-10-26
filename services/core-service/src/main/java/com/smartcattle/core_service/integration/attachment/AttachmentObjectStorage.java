package com.smartcattle.core_service.integration.attachment;

import java.io.InputStream;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;

/** Server-owned UUID namespace only. HEAD metadata is not content verification. */
public interface AttachmentObjectStorage extends AutoCloseable {
    /** Local configuration check only: no network request or client-supplied storage options. */
    default void requireAvailable() {}
    /** Read-only authenticated bucket probe. Unknown providers fail closed. Does not prove privacy. */
    default boolean probeAvailable() { return false; }
    void put(UUID farmId, UUID attachmentId, UUID attemptId, Path file, String sha256);
    Optional<StoredObject> head(UUID farmId, UUID attachmentId, UUID attemptId);
    InputStream open(UUID farmId, UUID attachmentId, UUID attemptId);
    void delete(UUID farmId, UUID attachmentId, UUID attemptId);
    record StoredObject(long bytes, String sha256) {}
    @Override default void close() {}
}
