package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos.ProposalResponse;
import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos.ExecutionResult;
import com.smartcattle.core_service.domain.agent.AgentActionProposalRepository.ProposalRow;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
@RequiredArgsConstructor
public class AgentActionExecutionTx {
    private final AgentActionProposalService proposalService;
    private final AgentActionProposalRepository proposals;
    private final AgentConversationRepository conversations;
    private final AgentActionToolRegistry registry;
    private final SubscriptionFeatureGuard features;

    @Transactional
    public ProposalResponse execute(UUID farmId, UUID proposalId) {
        UUID actorId = proposalService.actor(farmId);
        ProposalRow row = proposals.lockOwned(farmId, actorId, proposalId);
        proposalService.requireToolRole(farmId, row);
        if ("SUCCEEDED".equals(row.executionStatus())) return proposalService.response(row);
        if (!"CONFIRMED_PENDING_EXECUTION".equals(row.confirmationStatus())) {
            throw new AppException(ErrorCode.CONFLICT, "Proposal is not confirmed for execution");
        }
        if (row.expired() || "EXPIRED".equals(row.executionStatus())) {
            throw new AgentActionProposalExpiredException();
        }
        conversations.get(farmId, actorId, row.conversationId());
        AgentActionToolRegistry.ValidatedAction action = registry.validateStored(row, actorId);
        features.requireCapability(farmId, Capability.AI_AGENT);
        ExecutionResult created = registry.execute(farmId, proposalId, action);
        if (!proposals.markSucceeded(proposalId, created.resourceId())) {
            throw new AgentActionProposalExpiredException();
        }
        proposals.appendEvent(proposalId, actorId, "EXEC_OK");
        ProposalResponse result = proposalService.response(proposals.findOwned(farmId, actorId, proposalId));
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void beforeCommit(boolean readOnly) {
                proposals.requireUnexpiredSuccess(proposalId);
            }
        });
        return result;
    }
}
