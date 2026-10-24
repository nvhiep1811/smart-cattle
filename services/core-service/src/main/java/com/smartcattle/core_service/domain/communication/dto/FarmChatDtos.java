package com.smartcattle.core_service.domain.communication.dto;

import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.FileSummary;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class FarmChatDtos {
    private FarmChatDtos() { }

    public enum ConversationType { DIRECT, GROUP }

    public enum ConversationStatus { ACTIVE }

    public record CreateConversationRequest(
            @NotNull ConversationType conversationType,
            @Size(max = 160) String title,
            @NotEmpty @Size(max = 49) List<@NotNull UUID> memberMembershipIds,
            @Size(max = 10000) String initialMessage) { }

    public record MessageRequest(@Size(max = 10000) String content,
            @Size(max = 5) List<@NotNull UUID> attachmentIds) {
        public MessageRequest { if (attachmentIds == null) attachmentIds = List.of(); }
        public MessageRequest(String content) { this(content, List.of()); }
    }

    public record CreateCommand(ConversationType conversationType, String title,
            List<UUID> targetMembershipIds, String initialMessage) { }

    public record Conversation(UUID id, UUID farmId, ConversationType conversationType,
            String title, ConversationStatus status, UUID createdBy, Instant createdAt,
            Instant updatedAt, long messageCount, long memberCount) { }

    public record Member(UUID membershipId, UUID userId, String displayName,
            FarmRole role, Instant joinedAt) { }

    public record Message(UUID id, UUID conversationId, UUID senderMembershipId,
            String content, long sequence, String messageStatus, Instant sentAt, List<FileSummary> attachments) {
        public Message { attachments = attachments == null ? List.of() : List.copyOf(attachments); }
        public Message(UUID id, UUID conversationId, UUID senderMembershipId,
                String content, long sequence, String messageStatus, Instant sentAt) {
            this(id, conversationId, senderMembershipId, content, sequence, messageStatus, sentAt, List.of());
        }
        public Message withAttachments(List<FileSummary> files) {
            return new Message(id, conversationId, senderMembershipId, content, sequence, messageStatus, sentAt, files);
        }
    }
}
