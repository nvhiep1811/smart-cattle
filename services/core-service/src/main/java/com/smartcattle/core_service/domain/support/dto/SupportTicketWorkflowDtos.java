package com.smartcattle.core_service.domain.support.dto;

import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Status;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Category;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Priority;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.FileSummary;

public final class SupportTicketWorkflowDtos {
    private SupportTicketWorkflowDtos() { }
    /** Up to five uploaded files (see core-attachments-handoff.md); content may be empty when files are sent. */
    public record Reply(@Size(max = 10000) String content, @Size(max = 5) List<@NotNull UUID> attachmentIds) {
        public Reply { attachmentIds=attachmentIds==null?List.of():List.copyOf(attachmentIds); }
        public Reply(String content) { this(content,List.of()); }
    }
    public enum MessageKind { REPLY, REOPEN_REASON }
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
            MessageKind kind, List<FileSummary> attachments) {
        public Message { attachments=attachments==null?List.of():List.copyOf(attachments); kind=kind==null?MessageKind.REPLY:kind; }
        public Message(UUID id,UUID ticketId,UUID senderUserId,String content,long sequence,Instant createdAt) {
            this(id,ticketId,senderUserId,content,sequence,createdAt,MessageKind.REPLY,List.of());
        }
        public Message withAttachments(List<FileSummary> files) {
            return new Message(id,ticketId,senderUserId,content,sequence,createdAt,kind,files);
        }
    }
}
