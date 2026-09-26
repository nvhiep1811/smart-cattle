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
import java.util.UUID;

public final class SupportTicketWorkflowDtos {
    private SupportTicketWorkflowDtos() { }
    public record Reply(@NotBlank @Size(max = 10000) String content) { }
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
    public record Message(UUID id, UUID ticketId, UUID senderUserId, String content, long sequence, Instant createdAt) { }
}
