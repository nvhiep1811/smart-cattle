package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos.CreateRequest;
import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos.ProposalResponse;
import com.smartcattle.core_service.domain.agent.AgentActionProposalRepository.ProposalRow;
import com.smartcattle.core_service.domain.operations.care.CareDtos.CareSchedule;
import com.smartcattle.core_service.domain.operations.care.CareDtos.ScheduleRequest;
import com.smartcattle.core_service.domain.operations.care.CareService;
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
    private final CareScheduleProposalPolicy policy;
    private final CareService care;

    @Transactional
    public ProposalResponse execute(UUID farmId, UUID proposalId) {
        UUID actorId = proposalService.owner(farmId);
        ProposalRow row = proposals.lockOwned(farmId, actorId, proposalId);
        if ("SUCCEEDED".equals(row.executionStatus())) return proposalService.response(row);
        if (!"CONFIRMED_PENDING_EXECUTION".equals(row.confirmationStatus())) {
            throw new AppException(ErrorCode.CONFLICT, "Proposal is not confirmed for execution");
        }
        if (row.expired() || "EXPIRED".equals(row.executionStatus())) {
            throw new AgentActionProposalExpiredException();
        }
        conversations.get(farmId, actorId, row.conversationId());
        CreateRequest request = row.proposedChanges();
        policy.validate(farmId, request);
        ScheduleRequest schedule = new ScheduleRequest(request.barnId(), request.cattleId(),
                request.taskContent(), request.scheduledAt(), request.priority(), request.assignedMembershipId());
        CareSchedule created = care.createSchedule(farmId, "agent-proposal:" + proposalId, schedule);
        if (!proposals.markSucceeded(proposalId, created.id())) {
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
