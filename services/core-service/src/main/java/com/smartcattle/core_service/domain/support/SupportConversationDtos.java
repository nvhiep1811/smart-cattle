package com.smartcattle.core_service.domain.support;

import com.smartcattle.core_service.domain.support.SupportTicketDtos.MemberRole;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class SupportConversationDtos {
    private SupportConversationDtos() { }

    public record Content(@NotBlank @Size(max = 10000) String content) { }

    /** openedByName: display name, else username. openedByRole: null once the opener leaves the farm. */
    public record Conversation(UUID id, UUID farmId, UUID openedBy,
            Instant createdAt, Instant updatedAt, long messageCount,
            String openedByName, MemberRole openedByRole) { }

    public record Message(UUID id, UUID conversationId, UUID senderUserId,
            String content, long sequence, Instant createdAt) { }
}
