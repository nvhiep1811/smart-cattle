package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.agent.AgentDtos.Conversation;
import com.smartcattle.core_service.domain.agent.AgentDtos.Message;
import com.smartcattle.core_service.domain.agent.AgentDtos.MessageRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AgentConversationService {
    private final TenantAccessPolicy access;
    private final AgentConversationRepository conversations;
    private final AgentIntentPlanner planner;
    private final AgentReadTools tools;

    @Transactional
    public Conversation create(UUID farmId) {
        return conversations.create(farmId, user(farmId));
    }

    @Transactional(readOnly = true)
    public Conversation get(UUID farmId, UUID id) {
        return conversations.get(farmId, user(farmId), id);
    }

    public Message send(UUID farmId, UUID conversationId, MessageRequest request) {
        if (request == null || request.content() == null || request.content().isBlank()
                || request.content().length() > 2000 || request.content().indexOf('\0') >= 0) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid agent message");
        }
        String prompt = request.content().strip();
        UUID userId = user(farmId);
        conversations.get(farmId, userId, conversationId);

        AgentIntent intent = planner.plan(prompt);
        AgentReadTools.Result result = "none".equals(intent.toolName())
                ? new AgentReadTools.Result(null, "I can currently look up cattle and growth records only.", null)
                : tools.execute(farmId, intent);

        user(farmId);
        return conversations.saveExchange(farmId, userId, conversationId, prompt, result);
    }

    private UUID user(UUID farmId) {
        if (farmId == null) throw new AppException(ErrorCode.INVALID_INPUT, "X-Farm-Id is required");
        return access.require(farmId, false).getUser().getId();
    }
}
