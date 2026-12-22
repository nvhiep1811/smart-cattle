package com.smartcattle.core_service.domain.attachment.api;

import java.util.UUID;

/** Public identity, scope and lifecycle values; persistence state remains internal. */
public final class AttachmentContext {
    private AttachmentContext() { }
    public enum Purpose {
        FARM_CHAT_MESSAGE, SUPPORT_CONVERSATION_MESSAGE, SUPPORT_TICKET_MESSAGE,
        SUPPORT_CONVERSATION_CREATE, SUPPORT_TICKET_CREATE, VACCINATION_EVIDENCE, WORK_TASK_EVIDENCE, HEALTH_RECORD_EVIDENCE,
        LATE_HEALTH_EVIDENCE,
        /** A page of an intake's purchase papers (tủ hồ sơ của lô), uploaded for the intake's work task. */
        LOT_DOCUMENT,
        /** A page of purchase/sale papers uploaded by an owner before creating an intake or adding to a lot. */
        LOT_DOCUMENT_CREATE;

        public boolean isCreate() {
            return this == SUPPORT_CONVERSATION_CREATE || this == SUPPORT_TICKET_CREATE || this == LOT_DOCUMENT_CREATE;
        }
        /** Photo evidence owned by an operations feature (its handler decides access); JPEG/PNG only. */
        public boolean isPhotoEvidence() {
            return this == VACCINATION_EVIDENCE || this == WORK_TASK_EVIDENCE
                    || this == HEALTH_RECORD_EVIDENCE || this == LATE_HEALTH_EVIDENCE;
        }
        /** Lot paper uploads (tủ hồ sơ của lô): JPEG, PNG, or PDF. */
        public boolean isLotPaper() {
            return this == LOT_DOCUMENT || this == LOT_DOCUMENT_CREATE;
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
