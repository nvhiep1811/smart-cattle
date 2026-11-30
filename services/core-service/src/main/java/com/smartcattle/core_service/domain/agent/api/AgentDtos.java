package com.smartcattle.core_service.domain.agent.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.smartcattle.core_service.domain.business_tool.api.SourceRef;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class AgentDtos {
    private AgentDtos() { }

    public record ConversationSummary(UUID id, UUID farmId, Instant createdAt, Instant updatedAt, String title) { }

    public record Conversation(UUID id, UUID farmId, Instant createdAt, Instant updatedAt,
                               List<Message> messages, String title) { }

    public record ConversationTitleRequest(@NotBlank String title) { }

    public enum ReplyKind { READ, ADVICE, CLARIFICATION, UNSUPPORTED, FAILURE }

    public record SuggestedAction(String toolName, UUID sourceMessageId) { }

    public record AgentTurn(ReplyKind kind, String toolName, String reply,
                            Object data, List<SourceRef> sources,
                            String suggestedToolName, String replyLocale, Integer presentationVersion) {
        public AgentTurn(ReplyKind kind, String toolName, String reply,
                         Object data, List<SourceRef> sources) {
            this(kind, toolName, reply, data, sources, null, null, null);
        }
    }

    /** answered: a READ whose content is the user's answer written from the tool's values (show it), else absent. */
    public record Message(UUID id, String role, String content, String toolName,
                          Object data, ReplyKind kind, List<SourceRef> sources, Instant createdAt,
                          @JsonInclude(JsonInclude.Include.NON_NULL) SuggestedAction suggestedAction,
                          @JsonInclude(JsonInclude.Include.NON_NULL) Boolean answered) {
        public Message(UUID id, String role, String content, String toolName,
                       Object data, ReplyKind kind, List<SourceRef> sources, Instant createdAt,
                       SuggestedAction suggestedAction) {
            this(id, role, content, toolName, data, kind, sources, createdAt, suggestedAction, null);
        }
        public Message(UUID id, String role, String content, String toolName,
                       Object data, ReplyKind kind, List<SourceRef> sources, Instant createdAt) {
            this(id, role, content, toolName, data, kind, sources, createdAt, null, null);
        }

        public Message(UUID id, String role, String content, String toolName,
                       Object data, Instant createdAt) {
            this(id, role, content, toolName, data, null, null, createdAt, null, null);
        }
    }

    /** Structured active-screen identifiers supplied by mobile/web; always server-verified for BOLA before use. */
    public record ScreenContext(UUID cattleId, UUID barnId, UUID taskId) {
        public boolean isEmpty() {
            return cattleId == null && barnId == null && taskId == null;
        }
    }

    public record MessageRequest(@NotBlank @Size(max = 2000) String content,
                                 @Size(max = 64) String locale,
                                 Boolean includeActionSuggestion,
                                 ScreenContext screenContext) {
        public MessageRequest(String content) {
            this(content, null, null, null);
        }

        public MessageRequest(String content, String locale) {
            this(content, locale, null, null);
        }

        public MessageRequest(String content, String locale, Boolean includeActionSuggestion) {
            this(content, locale, includeActionSuggestion, null);
        }

        public boolean wantsActionSuggestion() {
            return Boolean.TRUE.equals(includeActionSuggestion);
        }
    }
}
