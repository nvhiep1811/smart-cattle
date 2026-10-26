package com.smartcattle.core_service.domain.support.dto;

import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.FileSummary;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.MemberRole;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class SupportConversationDtos {
    private SupportConversationDtos() { }

    public record Content(@Size(max = 10000) String content,
            @Size(max = 5) List<@NotNull UUID> attachmentIds) {
        public Content { if (attachmentIds == null) attachmentIds = List.of(); }
        public Content(String content) { this(content, List.of()); }
    }

    public record CreateContent(@NotBlank @Size(max = 10000) String content, UUID attachmentDraftId,
            @Size(max = 5) List<@NotNull UUID> attachmentIds) {
        public CreateContent { if (attachmentIds == null) attachmentIds = List.of(); }
    }

    /** Exact pre-attachment canonical payload, including its field order. */
    public record LegacyContent(String content) { }

    /** openedByName: display name, else username. openedByRole: null once the opener leaves the farm. */
    public record Conversation(UUID id, UUID farmId, UUID openedBy,
            Instant createdAt, Instant updatedAt, long messageCount,
            String openedByName, MemberRole openedByRole) { }

    public record Message(UUID id, UUID conversationId, UUID senderUserId,
            String content, long sequence, Instant createdAt, List<FileSummary> attachments) {
        public Message { attachments = attachments == null ? List.of() : List.copyOf(attachments); }
        public Message(UUID id, UUID conversationId, UUID senderUserId, String content, long sequence, Instant createdAt) {
            this(id, conversationId, senderUserId, content, sequence, createdAt, List.of());
        }
        public Message withAttachments(List<FileSummary> files) {
            return new Message(id, conversationId, senderUserId, content, sequence, createdAt, files);
        }
    }
}
