package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.domain.agent.dialogue.AgentActionExecutionAudit;
import com.smartcattle.core_service.domain.agent.dialogue.AgentActionProposalService;

import com.smartcattle.core_service.domain.business_tool.execution.BusinessActionRegistry;

import com.smartcattle.core_service.domain.business_tool.proposal.ProposalRepository;

import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.api.ProposalSnapshot;
import com.smartcattle.core_service.domain.business_tool.service.SharedProposalLifecycle;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentActionExecutionAuditTest {
    @Test
    void failedWorkerExecutionUsesCreatorMembershipForSafeAudit() {
        UUID farmId = UUID.randomUUID();
        UUID proposalId = UUID.randomUUID();
        UUID workerId = UUID.randomUUID();
        AgentActionProposalService service = mock(AgentActionProposalService.class);
        ProposalRepository proposals = mock(ProposalRepository.class);
        ProposalSnapshot row = new ProposalSnapshot(proposalId, UUID.randomUUID(), farmId, workerId,
                "care_record.create", "CATTLE", UUID.randomUUID(), null,
                "CONFIRMED_PENDING_EXECUTION", "NOT_EXECUTED", Instant.now().plusSeconds(600),
                false, null, null, null);
        when(service.actor(farmId)).thenReturn(workerId);
        when(proposals.lockOwned(farmId, workerId, proposalId)).thenReturn(row);

        new AgentActionExecutionAudit(service, proposals, new SharedProposalLifecycle(proposals, mock(BusinessActionRegistry.class)))
                .recordFailure(farmId, proposalId, ErrorCode.CONFLICT);

        verify(proposals).appendFailureEvent(proposalId, workerId, ErrorCode.CONFLICT);
    }

    @Test
    void expiredWorkerExecutionRecordsOneExpiryEvent() {
        UUID farmId = UUID.randomUUID();
        UUID proposalId = UUID.randomUUID();
        UUID workerId = UUID.randomUUID();
        AgentActionProposalService service = mock(AgentActionProposalService.class);
        ProposalRepository proposals = mock(ProposalRepository.class);
        ProposalSnapshot row = new ProposalSnapshot(proposalId, UUID.randomUUID(), farmId, workerId,
                "feeding_log.create", "BARN", UUID.randomUUID(), null,
                "CONFIRMED_PENDING_EXECUTION", "NOT_EXECUTED", Instant.now().minusSeconds(1),
                true, null, null, null);
        when(service.actor(farmId)).thenReturn(workerId);
        when(proposals.lockOwned(farmId, workerId, proposalId)).thenReturn(row);
        when(proposals.markExecutionExpired(proposalId)).thenReturn(true);

        new AgentActionExecutionAudit(service, proposals, new SharedProposalLifecycle(proposals, mock(BusinessActionRegistry.class)))
                .recordExpiry(farmId, proposalId);

        verify(proposals).appendEvent(proposalId, workerId, "EXEC_EXPIRE");
    }
}
