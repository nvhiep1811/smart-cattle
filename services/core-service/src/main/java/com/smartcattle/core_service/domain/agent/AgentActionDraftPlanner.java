package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.integration.ai.gateway.AiInvocationContext;

public interface AgentActionDraftPlanner {
    AgentActionDraftChoice plan(String content);
    default AgentActionDraftChoice plan(AiInvocationContext context, String content) {
        context.requireLegacyAllowed(); return plan(content);
    }
}
