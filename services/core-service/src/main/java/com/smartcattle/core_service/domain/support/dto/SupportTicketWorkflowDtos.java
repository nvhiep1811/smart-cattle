package com.smartcattle.core_service.domain.support.dto;

import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Status;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Category;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Priority;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;
import java.util.List;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.FileSummary;

public final class SupportTicketWorkflowDtos {
    private SupportTicketWorkflowDtos() { }
    public record Reply(@Size(max = 10000) String content, @Size(max = 5) List<@NotNull UUID> attachmentIds) {
        public Reply { attachmentIds=attachmentIds==null?List.of():List.copyOf(attachmentIds); }
        public Reply(String content) { this(content,List.of()); }
    }
    public record Accept(@NotNull @PositiveOrZero Long expectedVersion) { }
    public record Reopen(@NotBlank @Size(max = 10000) String reason,
            @NotNull @PositiveOrZero Long expectedVersion) { }
    public record ChangeStatus(@NotNull Status status, @NotNull @PositiveOrZero Long expectedVersion) { }
    public record Assign(@NotNull UUID assignedAdminId, @NotNull @PositiveOrZero Long expectedVersion) { }
    public record Classification(@NotNull Category category, @NotNull Priority priority,
            @NotNull @PositiveOrZero Long expectedVersion) { }
    public record Message(UUID id, UUID ticketId, UUID senderUserId, String content, long sequence, Instant createdAt,List<FileSummary> attachments) {
        public Message { attachments=attachments==null?List.of():List.copyOf(attachments); }
        public Message(UUID id,UUID ticketId,UUID senderUserId,String content,long sequence,Instant createdAt) {
            this(id,ticketId,senderUserId,content,sequence,createdAt,List.of());
        }
        public Message withAttachments(List<FileSummary> files) { return new Message(id,ticketId,senderUserId,content,sequence,createdAt,files); }
    }
}
