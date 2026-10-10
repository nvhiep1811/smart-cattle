package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.agent.AgentDtos.ReplyKind;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;

/** Structured model output. None of these values grants authority. */
public record AgentIntent(ReplyKind kind, String toolName, String resourceId, String search,
                          String from, String to, Boolean unreadOnly, String missingField) {
    public AgentIntent(String toolName, String cattleId, String search) {
        this("none".equals(toolName) ? ReplyKind.UNSUPPORTED : ReplyKind.READ,
                toolName, cattleId, search, null, null, null, null);
    }

    public String cattleId() {
        return resourceId;
    }

    public AgentIntent asRead() {
        if (kind != ReplyKind.ADVICE) throw new AppException(ErrorCode.INVALID_INPUT, "Expected scoped advice");
        GeminiIntentDecoder.validateRead(this);
        return new AgentIntent(ReplyKind.READ, toolName, resourceId, search, from, to, unreadOnly, missingField);
    }
}
