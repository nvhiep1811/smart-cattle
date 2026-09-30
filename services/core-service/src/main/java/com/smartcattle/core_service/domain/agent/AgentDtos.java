package com.smartcattle.core_service.domain.agent;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class AgentDtos {
    private AgentDtos() { }

    public record Conversation(UUID id, UUID farmId, Instant createdAt, Instant updatedAt,
                               List<Message> messages) { }

    public enum ReplyKind { READ, ADVICE, CLARIFICATION, UNSUPPORTED, FAILURE }

    public record SourceRef(String resourceType, UUID resourceId) { }

    public record AgentTurn(ReplyKind kind, String toolName, String reply,
                            Object data, List<SourceRef> sources) { }

    public record Message(UUID id, String role, String content, String toolName,
                          Object data, ReplyKind kind, List<SourceRef> sources, Instant createdAt) {
        public Message(UUID id, String role, String content, String toolName,
                       Object data, Instant createdAt) {
            this(id, role, content, toolName, data, null, null, createdAt);
        }
    }

    public record MessageRequest(@NotBlank @Size(max = 2000) String content) { }
}
