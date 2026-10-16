package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos.ProposalResponse;
import com.smartcattle.core_service.domain.agent.AgentActionProposalRepository.ProposalRow;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import com.smartcattle.core_service.domain.business_tool.service.SharedProposalLifecycle;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AgentActionExecutionTx {
    private final AgentActionProposalService proposalService;
    private final AgentActionProposalRepository proposals;
    private final AgentConversationRepository conversations;
    private final SubscriptionFeatureGuard features;
    private final SharedProposalLifecycle lifecycle;

    @Transactional
    public ProposalResponse execute(UUID farmId, UUID proposalId) {
        UUID actorId = proposalService.actor(farmId);
        ProposalRow row = proposals.lockOwned(farmId, actorId, proposalId);
        proposalService.requireToolRole(farmId, row);
        lifecycle.execute(row, actorId, () -> {
            conversations.get(farmId, actorId, row.conversationId());
            features.requireCapability(farmId, Capability.AI_AGENT);
        }, () -> { });
        return proposalService.response(proposals.findOwned(farmId, actorId, proposalId));
    }
}
