package com.smartcattle.core_service.domain.agent;

public interface AgentActionDraftPlanner {
    AgentActionDraftChoice plan(String content);
}
