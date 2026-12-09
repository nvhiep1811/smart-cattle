package com.smartcattle.core_service.domain.notifications.api;

import com.smartcattle.core_service.domain.notifications.dto.NotificationPreferences.Type;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Internal producer contract. Recipient and occurrence revision are revalidated by the owning feature. */
public record NotificationEvent(UUID farmId, UUID recipientUserId, UUID recipientMembershipId, Code code,
        UUID resourceId, String revision, UUID actorUserId, Map<String, Object> params, Instant expiresAt) {
    public NotificationEvent {
        Objects.requireNonNull(farmId); Objects.requireNonNull(recipientUserId); Objects.requireNonNull(recipientMembershipId);
        Objects.requireNonNull(code); Objects.requireNonNull(resourceId); Objects.requireNonNull(expiresAt);
        if (revision == null || revision.isBlank() || revision.length() > 200) throw new IllegalArgumentException("Invalid notification revision");
        params = Map.copyOf(params);
    }

    /** A family is usable only when exactly one producer-owned authority is registered for it. */
    public enum Code {
        WORK_ASSIGNED(Type.WORK, "WORK_TASK"), WORK_COMPLETED(Type.WORK, "WORK_TASK"),
        WORK_REPLAN_REQUIRED(Type.WORK, "WORK_TASK"), HEALTH_RECORDED(Type.HEALTH, "HEALTH_RECORD"),
        SUPPORT_REPLY(Type.SYSTEM, "SUPPORT_TICKET"), SUPPORT_STATUS_CHANGED(Type.SYSTEM, "SUPPORT_TICKET"),
        SUPPORT_AUTO_CLOSED(Type.SYSTEM, "SUPPORT_TICKET"),
        FIELD_REQUEST_CREATED(Type.WORK, "FIELD_REQUEST"), FIELD_REQUEST_DECIDED(Type.WORK, "FIELD_REQUEST"),
        DELEGATED_CREATED(Type.WORK, "DELEGATED_PROPOSAL"), DELEGATED_WITHDRAWN(Type.WORK, "DELEGATED_PROPOSAL"),
        DELEGATED_DECIDED(Type.WORK, "DELEGATED_PROPOSAL"), DELEGATED_SUCCEEDED(Type.WORK, "DELEGATED_PROPOSAL"),
        VACCINATION_REVIEW(Type.HEALTH, "VACCINATION_SESSION"), WORK_DUE(Type.SCHEDULE, "WORK_TASK"),
        UNASSIGNED_CARE_DUE(Type.SCHEDULE, "CARE_SCHEDULE"), UNASSIGNED_FEEDING_DUE(Type.SCHEDULE, "FEEDING_SCHEDULE"),
        UNASSIGNED_VACCINATION_DUE(Type.SCHEDULE, "VACCINATION_SCHEDULE"),
        LOW_STOCK(Type.SYSTEM, "STOCK_ITEM"),
        SUBSCRIPTION_UPGRADED(Type.SYSTEM, "OWNER_PLAN_TERM"),
        SUBSCRIPTION_DOWNGRADE_SCHEDULED(Type.SYSTEM, "OWNER_PLAN_TERM"),
        SUBSCRIPTION_DOWNGRADE_CANCELLED(Type.SYSTEM, "OWNER_PLAN_TERM"),
        SUBSCRIPTION_EXPIRY_REMINDER(Type.SYSTEM, "OWNER_PLAN_TERM"),
        SUBSCRIPTION_GRACE_STARTED(Type.SYSTEM, "OWNER_PLAN_TERM"),
        SUBSCRIPTION_RETURNED_TO_FREE(Type.SYSTEM, "OWNER_PLAN_TERM"),
        SUBSCRIPTION_OVER_LIMIT(Type.SYSTEM, "OWNER_PLAN_TERM");
        private final Type type;
        private final String resourceType;
        Code(Type type, String resourceType) { this.type = type; this.resourceType = resourceType; }
        public Type type() { return type; }
        public String resourceType() { return resourceType; }
        public String presentationCode() {
            return switch (this) {
                case UNASSIGNED_CARE_DUE, UNASSIGNED_FEEDING_DUE, UNASSIGNED_VACCINATION_DUE -> "UNASSIGNED_DUE";
                default -> name();
            };
        }
    }
}
