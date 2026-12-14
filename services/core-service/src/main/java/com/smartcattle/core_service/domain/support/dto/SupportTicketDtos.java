package com.smartcattle.core_service.domain.support.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;
import java.util.List;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.FileSummary;

public final class SupportTicketDtos {
    private SupportTicketDtos() { }

    public enum Category { TECHNICAL, ACCOUNT, BILLING, OTHER }
    public enum Priority { LOW, NORMAL, HIGH }
    public enum Status { OPEN, IN_PROGRESS, RESOLVED, CLOSED }
    public enum SenderRole { MEMBER, ADMIN }
    public enum CloseReason { MEMBER_ACCEPTED, AUTO, ADMIN }
    /** The creator's role in the ticket's farm (farm_memberships.farm_role). */
    public enum MemberRole { FARM_OWNER, FIELD_WORKER }
    public enum EventType { ACCEPTED, RESOLVED, REOPENED, CLOSED, AUTO_CLOSED }
    public enum ActorRole { MEMBER, ADMIN, SYSTEM }

    public record CreateRequest(
            @NotBlank @Size(max = 200) String title,
            @NotBlank @Size(max = 10000) String content,
            @NotNull Category category,
            @NotNull Priority priority, UUID attachmentDraftId,
            @Size(max = 5) List<@NotNull UUID> attachmentIds) {
        public CreateRequest { attachmentIds=attachmentIds==null?List.of():List.copyOf(attachmentIds); }
        public CreateRequest(String title,String content,Category category,Priority priority) {
            this(title,content,category,priority,null,List.of());
        }
    }

    /** The original four-field receipt representation, including its field order. */
    public record LegacyCreate(String title,String content,Category category,Priority priority) { }

    /**
     * createdByName: display name, else username. createdByRole: null when the creator no longer has a
     * membership in the farm. acceptedAt, reopenCount and lastReopenedAt come from the audit log: the first
     * OPEN → IN_PROGRESS, and each RESOLVED → IN_PROGRESS made by the creator ("Chưa ổn").
     */
    public record Summary(UUID id, UUID farmId, UUID createdBy, String title,
            Category category, Priority priority, Status status, UUID assignedAdminId,
            Instant createdAt, Instant updatedAt, long version,
            SenderRole lastMessageBy, Instant lastMessageAt,
            Instant resolvedAt, Instant autoCloseAt, Instant closedAt, CloseReason closeReason,
            String createdByName, MemberRole createdByRole, Integer rating,
            Instant acceptedAt, int reopenCount, Instant lastReopenedAt, boolean planPriority) {
        public Summary(UUID id, UUID farmId, UUID createdBy, String title,
                Category category, Priority priority, Status status, UUID assignedAdminId,
                Instant createdAt, Instant updatedAt, long version,
                SenderRole lastMessageBy, Instant lastMessageAt,
                Instant resolvedAt, Instant autoCloseAt, Instant closedAt, CloseReason closeReason,
                String createdByName, MemberRole createdByRole, Integer rating,
                Instant acceptedAt, int reopenCount, Instant lastReopenedAt) {
            this(id, farmId, createdBy, title, category, priority, status, assignedAdminId,
                    createdAt, updatedAt, version, lastMessageBy, lastMessageAt, resolvedAt,
                    autoCloseAt, closedAt, closeReason, createdByName, createdByRole, rating,
                    acceptedAt, reopenCount, lastReopenedAt, false);
        }
    }

    public record Detail(UUID id, UUID farmId, UUID createdBy, String title, String content,
            Category category, Priority priority, Status status, UUID assignedAdminId,
            Instant createdAt, Instant updatedAt, long version,
            SenderRole lastMessageBy, Instant lastMessageAt,
            Instant resolvedAt, Instant autoCloseAt, Instant closedAt, CloseReason closeReason,
            Integer rating, String ratingComment,
            String createdByName, MemberRole createdByRole,
            Instant acceptedAt, int reopenCount, Instant lastReopenedAt,
            List<FileSummary> attachments, boolean planPriority) {
        public Detail { attachments=attachments==null?List.of():List.copyOf(attachments); }
        /** Backward-compatible constructor with attachments and default planPriority=false. */
        public Detail(UUID id, UUID farmId, UUID createdBy, String title, String content,
                Category category, Priority priority, Status status, UUID assignedAdminId,
                Instant createdAt, Instant updatedAt, long version,
                SenderRole lastMessageBy, Instant lastMessageAt,
                Instant resolvedAt, Instant autoCloseAt, Instant closedAt, CloseReason closeReason,
                Integer rating, String ratingComment,
                String createdByName, MemberRole createdByRole,
                Instant acceptedAt, int reopenCount, Instant lastReopenedAt,
                List<FileSummary> attachments) {
            this(id,farmId,createdBy,title,content,category,priority,status,assignedAdminId,createdAt,updatedAt,version,
                    lastMessageBy,lastMessageAt,resolvedAt,autoCloseAt,closedAt,closeReason,rating,ratingComment,
                    createdByName,createdByRole,acceptedAt,reopenCount,lastReopenedAt,attachments,false);
        }
        public Detail(UUID id, UUID farmId, UUID createdBy, String title, String content,
                Category category, Priority priority, Status status, UUID assignedAdminId,
                Instant createdAt, Instant updatedAt, long version,
                SenderRole lastMessageBy, Instant lastMessageAt,
                Instant resolvedAt, Instant autoCloseAt, Instant closedAt, CloseReason closeReason,
                Integer rating, String ratingComment,
                String createdByName, MemberRole createdByRole,
                Instant acceptedAt, int reopenCount, Instant lastReopenedAt) {
            this(id,farmId,createdBy,title,content,category,priority,status,assignedAdminId,createdAt,updatedAt,version,
                    lastMessageBy,lastMessageAt,resolvedAt,autoCloseAt,closedAt,closeReason,rating,ratingComment,
                    createdByName,createdByRole,acceptedAt,reopenCount,lastReopenedAt,List.of(),false);
        }
        public Detail withAttachments(List<FileSummary> files) {
            return new Detail(id,farmId,createdBy,title,content,category,priority,status,assignedAdminId,createdAt,updatedAt,version,
                    lastMessageBy,lastMessageAt,resolvedAt,autoCloseAt,closedAt,closeReason,rating,ratingComment,
                    createdByName,createdByRole,acceptedAt,reopenCount,lastReopenedAt,files,planPriority);
        }
    }

    /** Admin list filters; null means "any". closedTo is exclusive. */
    public record AdminFilter(UUID farmId, Status status, CloseReason closeReason,
            Instant closedFrom, Instant closedTo, String query) { }

    /** Closed tickets in a period. avgRating counts rated tickets only; both averages are null with no data. */
    public record Stats(long closedCount, Double avgRating, Long avgHandleMinutes,
            java.util.Map<CloseReason, Long> byCloseReason) { }

    /** A lifecycle step read from the audit log. reason: the "Chưa ổn" text; closeReason: on the close step. */
    public record Event(EventType type, Instant at, UUID actorId, ActorRole actorRole,
            String reason, CloseReason closeReason) { }

    /** Creation limits for the calling member in the selected farm. */
    public record Quota(long activeCount, int activeLimit, long createdToday, int dailyLimit, Instant dailyResetsAt) { }
}
