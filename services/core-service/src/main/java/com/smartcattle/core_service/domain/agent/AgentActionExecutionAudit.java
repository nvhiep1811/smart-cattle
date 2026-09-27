package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.AgentActionProposalRepository.ProposalRow;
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

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordExpiry(UUID farmId, UUID proposalId) {
        UUID actorId = proposalService.owner(farmId);
        ProposalRow row = proposals.lockOwned(farmId, actorId, proposalId);
        if (!"CONFIRMED_PENDING_EXECUTION".equals(row.confirmationStatus())
                || !"NOT_EXECUTED".equals(row.executionStatus())) return;
        if (proposals.markExecutionExpired(proposalId)) {
            proposals.appendEvent(proposalId, actorId, "EXEC_EXPIRE");
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(UUID farmId, UUID proposalId, ErrorCode code) {
        UUID actorId = proposalService.owner(farmId);
        ProposalRow row = proposals.lockOwned(farmId, actorId, proposalId);
        if (!"CONFIRMED_PENDING_EXECUTION".equals(row.confirmationStatus())
                || !"NOT_EXECUTED".equals(row.executionStatus()) || row.expired()) return;
        proposals.appendFailureEvent(proposalId, actorId, code);
    }
}
