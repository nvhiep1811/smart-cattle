package com.smartcattle.core_service.domain.agent.planning;

import com.smartcattle.core_service.domain.agent.api.AgentIntent;

import java.util.List;
import com.smartcattle.core_service.integration.ai.gateway.AiInvocationContext;

public interface AgentIntentPlanner {
    AgentIntent plan(String userMessage);

    default AgentIntent plan(String userMessage, List<String> priorUserMessages) {
        return plan(userMessage);
    }
    default AgentIntent plan(AiInvocationContext context, String message, List<String> history) {
        context.requireLegacyAllowed(); return plan(message, history);
    }

    default AgentIntent plan(AiInvocationContext context, String message, List<String> history,
                             List<String> screenContextHints) {
        return plan(context, message, history);
    }
}
