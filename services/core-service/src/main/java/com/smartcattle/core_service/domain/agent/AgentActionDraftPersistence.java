package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.agent.AgentActionDraftDtos.DraftDecision;
import com.smartcattle.core_service.domain.agent.AgentActionDraftDtos.DraftResponse;
import com.smartcattle.core_service.domain.agent.AgentActionDraftDtos.Kind;
import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos.ProposalResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AgentActionDraftPersistence {
    private static final String UNAVAILABLE_MESSAGE = "Tạm thời chưa thể tạo đề xuất. Vui lòng thử lại.";

    private final AgentActionProposalService proposals;
    private final AgentConversationRepository conversations;

    @Transactional
    public DraftResponse persist(UUID farmId, UUID actorId, UUID conversationId,
                                 String content, DraftDecision decision) {
        if (!actorId.equals(proposals.actor(farmId))) throw new AgentConversationNotFoundException();
        conversations.saveDraftExchange(farmId, actorId, conversationId, content, decision.message());
        ProposalResponse proposal = null;
        if (decision.kind() == Kind.PROPOSAL) {
            proposal = decision.action() == null
                    ? proposals.create(farmId, conversationId, decision.request())
                    : proposals.createTyped(farmId, conversationId, decision.toolName(), decision.action());
        }
        return new DraftResponse(decision.kind(), decision.message(), proposal);
    }

    @Transactional
    public void persistFailureExchange(UUID farmId, UUID actorId, UUID conversationId, String content) {
        if (!actorId.equals(proposals.actor(farmId))) throw new AgentConversationNotFoundException();
        conversations.saveDraftExchange(farmId, actorId, conversationId, content, UNAVAILABLE_MESSAGE);
    }
}
