package com.smartcattle.core_service.domain.support;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class SupportConversationDtos {
    private SupportConversationDtos() { }

    public record Content(@NotBlank @Size(max = 10000) String content) { }

    public record Conversation(UUID id, UUID farmId, UUID openedBy,
            Instant createdAt, Instant updatedAt, long messageCount) { }

    public record Message(UUID id, UUID conversationId, UUID senderUserId,
            String content, long sequence, Instant createdAt) { }
}
