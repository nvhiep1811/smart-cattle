package com.smartcattle.core_service.domain.agent;

import java.util.List;

public interface AgentIntentPlanner {
    AgentIntent plan(String userMessage);

    default AgentIntent plan(String userMessage, List<String> priorUserMessages) {
        return plan(userMessage);
    }
}
