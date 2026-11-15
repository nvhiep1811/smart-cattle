package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import tools.jackson.databind.JsonNode;

import java.util.UUID;

/** Strict XOR parser for action-draft requests accepting either content or sourceMessageId. */
final class AgentActionDraftInputs {
    sealed interface Input permits Content, SourceMessage { }
    record Content(String content) implements Input { }
    record SourceMessage(UUID sourceMessageId) implements Input { }

    private AgentActionDraftInputs() { }

    static Input parse(JsonNode body) {
        if (body == null || !body.isObject() || body.size() != 1) {
            throw invalid();
        }
        if (body.has("content")) {
            JsonNode content = body.path("content");
            if (!content.isString()) {
                throw invalid();
            }
            return new Content(content.asString());
        }
        if (body.has("sourceMessageId")) {
            JsonNode source = body.path("sourceMessageId");
            if (!source.isString()) {
                throw invalid();
            }
            String raw = source.asString();
            try {
                UUID parsed = UUID.fromString(raw);
                if (!parsed.toString().equalsIgnoreCase(raw)) {
                    throw invalid();
                }
                return new SourceMessage(parsed);
            } catch (IllegalArgumentException exception) {
                throw invalid();
            }
        }
        throw invalid();
    }

    private static AppException invalid() {
        return new AppException(ErrorCode.INVALID_INPUT, "Invalid action draft request");
    }
}
