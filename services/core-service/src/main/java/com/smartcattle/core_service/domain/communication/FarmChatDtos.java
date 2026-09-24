package com.smartcattle.core_service.domain.communication;

import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import jakarta.validation.constraints.NotBlank;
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
            @NotEmpty List<@NotNull UUID> memberMembershipIds,
            @Size(max = 10000) String initialMessage) { }

    public record MessageRequest(@NotBlank @Size(max = 10000) String content) { }

    public record CreateCommand(ConversationType conversationType, String title,
            List<UUID> targetMembershipIds, String initialMessage) { }

    public record Conversation(UUID id, UUID farmId, ConversationType conversationType,
            String title, ConversationStatus status, UUID createdBy, Instant createdAt,
            Instant updatedAt, long messageCount, long memberCount) { }

    public record Member(UUID membershipId, UUID userId, String displayName,
            FarmRole role, Instant joinedAt) { }

    public record Message(UUID id, UUID conversationId, UUID senderMembershipId,
            String content, long sequence, String messageStatus, Instant sentAt) { }
}
