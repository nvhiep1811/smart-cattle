package com.smartcattle.core_service.domain.agent.api;

import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.api.ReadArguments;
import com.smartcattle.core_service.domain.business_tool.read.ToolQueryPolicy;

/** Structured model output. None of these values grants authority. */
public record AgentIntent(ReplyKind kind, String toolName, String resourceId, String search,
                          String from, String to, Boolean unreadOnly, String missingField, String cattleCode) {
    public AgentIntent(ReplyKind kind, String toolName, String resourceId, String search,
                       String from, String to, Boolean unreadOnly, String missingField) {
        this(kind, toolName, resourceId, search, from, to, unreadOnly, missingField, null);
    }

    public AgentIntent(String toolName, String cattleId, String search) {
        this("none".equals(toolName) ? ReplyKind.UNSUPPORTED : ReplyKind.READ,
                toolName, cattleId, search, null, null, null, null, null);
    }

    public String cattleId() {
        return resourceId;
    }

    public AgentIntent asRead() {
        if (kind != ReplyKind.ADVICE) throw new AppException(ErrorCode.INVALID_INPUT, "Expected scoped advice");
        ToolQueryPolicy.validateRead(new ReadArguments(toolName, resourceId, search, from, to, unreadOnly, missingField, cattleCode));
        return new AgentIntent(ReplyKind.READ, toolName, resourceId, search, from, to, unreadOnly, missingField, cattleCode);
    }
}
