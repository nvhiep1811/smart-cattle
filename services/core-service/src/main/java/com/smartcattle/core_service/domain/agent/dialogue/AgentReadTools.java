package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.domain.agent.api.AgentIntent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadProjection;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations.Result;
import com.smartcattle.core_service.domain.business_tool.api.ReadArguments;
import com.smartcattle.core_service.domain.business_tool.read.ToolQueryPolicy;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Model intent adapter only; domain reads and projections belong to business_tool. */
@Component
@RequiredArgsConstructor
public class AgentReadTools {
    private final BusinessReadOperations reads;
    private final BusinessReadProjection projection;

    public Result execute(UUID farmId, AgentIntent intent) {
        return execute(farmId, intent, true);
    }

    public Result execute(UUID farmId, AgentIntent intent, boolean owner) {
        if (farmId == null || intent == null || intent.kind() != ReplyKind.READ || intent.toolName() == null)
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid agent tool request");
        var query = ToolQueryPolicy.parse(new ReadArguments(intent.toolName(), intent.resourceId(), intent.search(),
                intent.from(), intent.to(), intent.unreadOnly(), intent.missingField(), intent.cattleCode()));
        return projection.project(reads.read(farmId, query), owner);
    }
}
