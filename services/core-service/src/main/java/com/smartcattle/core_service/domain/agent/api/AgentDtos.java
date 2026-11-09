package com.smartcattle.core_service.domain.agent.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import com.smartcattle.core_service.domain.business_tool.api.SourceRef;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class AgentDtos {
    private AgentDtos() { }

    /** title is the conversation's first question (at most 120 characters), null before anything was asked. */
    public record ConversationSummary(UUID id, UUID farmId, Instant createdAt, Instant updatedAt, String title) { }

    public record Conversation(UUID id, UUID farmId, Instant createdAt, Instant updatedAt,
                               List<Message> messages) { }

    public enum ReplyKind { READ, ADVICE, CLARIFICATION, UNSUPPORTED, FAILURE }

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
