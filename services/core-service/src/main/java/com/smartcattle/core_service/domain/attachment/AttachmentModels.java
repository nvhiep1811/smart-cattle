package com.smartcattle.core_service.domain.attachment;

import java.time.Instant;
import java.util.UUID;

public final class AttachmentModels {
    private AttachmentModels() { }
    public enum Purpose {
        FARM_CHAT_MESSAGE, SUPPORT_CONVERSATION_MESSAGE, SUPPORT_TICKET_MESSAGE,
        SUPPORT_CONVERSATION_CREATE, SUPPORT_TICKET_CREATE, VACCINATION_EVIDENCE;

        public boolean isCreate() {
            return this == SUPPORT_CONVERSATION_CREATE || this == SUPPORT_TICKET_CREATE;
        }
        public boolean isSupportMessage() {
            return this == SUPPORT_CONVERSATION_MESSAGE || this == SUPPORT_TICKET_MESSAGE;
        }
    }
    public enum State {
        PENDING_UPLOAD, UPLOADING, QUARANTINED, READY, BOUND, REJECTED, EXPIRED, CANCELLED, DELETE_PENDING, DELETED
    }
    public enum AccessChannel { TENANT, ADMIN }
    public record Caller(UUID userId, UUID farmId, AccessChannel channel) { }
    public record Scope(UUID farmId, UUID uploaderId, Purpose purpose, UUID parentId, UUID draftId) { }
    public record BindingTarget(UUID farmId, Purpose purpose, UUID parentId, UUID resourceId) { }
    record Manifest(UUID id, Scope scope, String fileName, String declaredMediaType, String verifiedMediaType,
            long expectedBytes, Long actualBytes, long reservedBytes, State state, Instant expiresAt) { }
    record Draft(UUID id, UUID farmId, UUID uploaderId, Purpose purpose, Instant expiresAt, Instant consumedAt) { }
    record Receipt(String requestHash, UUID resultId) { }
}
