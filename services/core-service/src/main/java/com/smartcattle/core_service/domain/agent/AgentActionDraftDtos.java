package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos.CreateRequest;
import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos.ProposalResponse;
import com.smartcattle.core_service.domain.agent.AgentActionToolRegistry.ValidatedAction;

public final class AgentActionDraftDtos {
    private AgentActionDraftDtos() { }

    public enum Kind { PROPOSAL, CLARIFICATION, UNSUPPORTED }

    public record DraftDecision(Kind kind, String message, CreateRequest request,
                                String toolName, ValidatedAction action) {
        public DraftDecision(Kind kind, String message, CreateRequest request) {
            this(kind, message, request, null, null);
        }
    }

    public record DraftResponse(Kind kind, String message, ProposalResponse proposal) { }
}
