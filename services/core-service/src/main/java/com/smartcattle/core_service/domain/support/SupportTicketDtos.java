package com.smartcattle.core_service.domain.support;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class SupportTicketDtos {
    private SupportTicketDtos() { }

    public enum Category { TECHNICAL, ACCOUNT, BILLING, OTHER }
    public enum Priority { LOW, NORMAL, HIGH }
    public enum Status { OPEN, IN_PROGRESS, RESOLVED, CLOSED }
    public enum SenderRole { MEMBER, ADMIN }
    public enum CloseReason { MEMBER_ACCEPTED, AUTO, ADMIN }

    public record CreateRequest(
            @NotBlank @Size(max = 200) String title,
            @NotBlank @Size(max = 10000) String content,
            @NotNull Category category,
            @NotNull Priority priority) { }

    public record Summary(UUID id, UUID farmId, UUID createdBy, String title,
            Category category, Priority priority, Status status, UUID assignedAdminId,
            Instant createdAt, Instant updatedAt, long version,
            SenderRole lastMessageBy, Instant lastMessageAt,
            Instant resolvedAt, Instant autoCloseAt, Instant closedAt, CloseReason closeReason) { }

    public record Detail(UUID id, UUID farmId, UUID createdBy, String title, String content,
            Category category, Priority priority, Status status, UUID assignedAdminId,
            Instant createdAt, Instant updatedAt, long version,
            SenderRole lastMessageBy, Instant lastMessageAt,
            Instant resolvedAt, Instant autoCloseAt, Instant closedAt, CloseReason closeReason,
            Integer rating, String ratingComment) { }

    /** Creation limits for the calling member in the selected farm. */
    public record Quota(long activeCount, int activeLimit, long createdToday, int dailyLimit, Instant dailyResetsAt) { }
}
