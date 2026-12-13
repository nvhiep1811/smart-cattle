package com.smartcattle.core_service.domain.agent.api;

import com.smartcattle.core_service.domain.business_tool.api.ProposalDrafts.Kind;



import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.CreateRequest;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.ProposalResponse;
import com.smartcattle.core_service.domain.business_tool.api.ValidatedAction;

public final class AgentActionDraftDtos {
    private AgentActionDraftDtos() { }

    public record DraftDecision(Kind kind, String message, CreateRequest request,
                                String toolName, ValidatedAction action, boolean awaitsWorkFinish) {
        public DraftDecision(Kind kind, String message, CreateRequest request) {
            this(kind, message, request, null, null);
        }

        public DraftDecision(Kind kind, String message, CreateRequest request, String toolName, ValidatedAction action) {
            this(kind, message, request, toolName, action, false);
        }
    }

    public record DraftResponse(Kind kind, String message, ProposalResponse proposal) { }
}
