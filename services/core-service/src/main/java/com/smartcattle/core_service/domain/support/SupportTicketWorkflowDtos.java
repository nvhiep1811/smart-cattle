package com.smartcattle.core_service.domain.support;

import com.smartcattle.core_service.domain.support.SupportTicketDtos.Status;
import com.smartcattle.core_service.domain.support.SupportTicketDtos.Category;
import com.smartcattle.core_service.domain.support.SupportTicketDtos.Priority;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class SupportTicketWorkflowDtos {
    private SupportTicketWorkflowDtos() { }
    /**
     * attachmentIds is reserved for file attachments: accepted in the contract today, and any non-empty
     * list is refused with ATTACHMENTS_NOT_SUPPORTED until uploads exist.
     */
    public record Reply(@NotBlank @Size(max = 10000) String content, List<String> attachmentIds) { }
    public enum MessageKind { REPLY, REOPEN_REASON }
    /** Reserved shape of a message attachment; messages carry an empty list until uploads exist. */
    public record Attachment(UUID id, String name, long size, String contentType, String url) { }
    /** rating/comment are optional; a comment needs a rating. */
    public record Accept(@NotNull @PositiveOrZero Long expectedVersion,
            @Min(1) @Max(5) Integer rating, @Size(max = 1000) String comment) {
        public Accept(Long expectedVersion) { this(expectedVersion, null, null); }
    }
    public record Reopen(@NotBlank @Size(max = 10000) String reason,
            @NotNull @PositiveOrZero Long expectedVersion) { }
    public record ChangeStatus(@NotNull Status status, @NotNull @PositiveOrZero Long expectedVersion) { }
    public record Assign(@NotNull UUID assignedAdminId, @NotNull @PositiveOrZero Long expectedVersion) { }
    public record Classification(@NotNull Category category, @NotNull Priority priority,
            @NotNull @PositiveOrZero Long expectedVersion) { }
    /** kind: REOPEN_REASON for the text the member typed with "Chưa ổn". */
    public record Message(UUID id, UUID ticketId, UUID senderUserId, String content, long sequence, Instant createdAt,
            MessageKind kind, List<Attachment> attachments) { }
}
