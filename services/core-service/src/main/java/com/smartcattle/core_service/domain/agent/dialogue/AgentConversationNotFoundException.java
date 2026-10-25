package com.smartcattle.core_service.domain.agent.dialogue;

public class AgentConversationNotFoundException extends RuntimeException {
    public AgentConversationNotFoundException() {
        super("Agent conversation not found");
    }
}
