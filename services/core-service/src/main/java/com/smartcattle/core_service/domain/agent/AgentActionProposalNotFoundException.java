package com.smartcattle.core_service.domain.agent;

public class AgentActionProposalNotFoundException extends RuntimeException {
    public AgentActionProposalNotFoundException() {
        super("Agent action proposal not found");
    }
}
