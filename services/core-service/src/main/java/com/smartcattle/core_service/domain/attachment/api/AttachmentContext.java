package com.smartcattle.core_service.domain.attachment.api;

import java.util.UUID;

/** Public identity, scope and lifecycle values; persistence state remains internal. */
public final class AttachmentContext {
    private AttachmentContext() { }
    public enum Purpose {
        FARM_CHAT_MESSAGE, SUPPORT_CONVERSATION_MESSAGE, SUPPORT_TICKET_MESSAGE,
        SUPPORT_CONVERSATION_CREATE, SUPPORT_TICKET_CREATE, VACCINATION_EVIDENCE, WORK_TASK_EVIDENCE, HEALTH_RECORD_EVIDENCE,
        /** A page of an intake's purchase papers (tủ hồ sơ của lô), uploaded for the intake's work task. */
        LOT_DOCUMENT;

        public boolean isCreate() {
            return this == SUPPORT_CONVERSATION_CREATE || this == SUPPORT_TICKET_CREATE;
        }
        /** Photo evidence owned by an operations feature (its handler decides access); JPEG/PNG only. */
        public boolean isPhotoEvidence() {
            return this == VACCINATION_EVIDENCE || this == WORK_TASK_EVIDENCE || this == HEALTH_RECORD_EVIDENCE
                    || this == LOT_DOCUMENT;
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
}
