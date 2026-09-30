package com.smartcattle.core_service.domain.agent;

public class AgentConversationNotFoundException extends RuntimeException {
    public AgentConversationNotFoundException() {
        super("Agent conversation not found");
    }
}
