package com.smartcattle.core_service.domain.attachment.internal;

import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Scope;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.State;
import java.time.Instant;
import java.util.UUID;

public final class AttachmentModels {
    private AttachmentModels() { }
    record Manifest(UUID id, Scope scope, String fileName, String declaredMediaType, String verifiedMediaType,
            long expectedBytes, Long actualBytes, long reservedBytes, State state, Instant expiresAt) { }
    record Draft(UUID id, UUID farmId, UUID uploaderId, Purpose purpose, Instant expiresAt, Instant consumedAt) { }
    record Receipt(String requestHash, UUID resultId) { }
}
