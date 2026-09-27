package com.smartcattle.core_service.domain.agent;

public interface AgentIntentPlanner {
    AgentIntent plan(String userMessage);
}
