package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.AgentActionProposalRepository.ProposalRow;
import com.smartcattle.core_service.domain.business_tool.service.SharedProposalLifecycle;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AgentActionExecutionAudit {
    private final AgentActionProposalService proposalService;
    private final AgentActionProposalRepository proposals;
    private final SharedProposalLifecycle lifecycle;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordExpiry(UUID farmId, UUID proposalId) {
        UUID actorId = proposalService.actor(farmId);
        ProposalRow row = proposals.lockOwned(farmId, actorId, proposalId);
        lifecycle.recordExpiry(row, actorId);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(UUID farmId, UUID proposalId, ErrorCode code) {
        UUID actorId = proposalService.actor(farmId);
        ProposalRow row = proposals.lockOwned(farmId, actorId, proposalId);
        lifecycle.recordFailure(row, actorId, code);
    }
}
