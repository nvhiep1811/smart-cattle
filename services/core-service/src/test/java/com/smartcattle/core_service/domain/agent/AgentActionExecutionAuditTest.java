package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.AgentActionProposalRepository.ProposalRow;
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
        AgentActionProposalRepository proposals = mock(AgentActionProposalRepository.class);
        ProposalRow row = new ProposalRow(proposalId, UUID.randomUUID(), farmId, workerId,
                "care_record.create", "CATTLE", UUID.randomUUID(), null,
                "CONFIRMED_PENDING_EXECUTION", "NOT_EXECUTED", Instant.now().plusSeconds(600),
                false, null, null, null);
        when(service.actor(farmId)).thenReturn(workerId);
        when(proposals.lockOwned(farmId, workerId, proposalId)).thenReturn(row);

        new AgentActionExecutionAudit(service, proposals, new SharedProposalLifecycle(proposals, mock(AgentActionToolRegistry.class)))
                .recordFailure(farmId, proposalId, ErrorCode.CONFLICT);

        verify(proposals).appendFailureEvent(proposalId, workerId, ErrorCode.CONFLICT);
    }

    @Test
    void expiredWorkerExecutionRecordsOneExpiryEvent() {
        UUID farmId = UUID.randomUUID();
        UUID proposalId = UUID.randomUUID();
        UUID workerId = UUID.randomUUID();
        AgentActionProposalService service = mock(AgentActionProposalService.class);
        AgentActionProposalRepository proposals = mock(AgentActionProposalRepository.class);
        ProposalRow row = new ProposalRow(proposalId, UUID.randomUUID(), farmId, workerId,
                "feeding_log.create", "BARN", UUID.randomUUID(), null,
                "CONFIRMED_PENDING_EXECUTION", "NOT_EXECUTED", Instant.now().minusSeconds(1),
                true, null, null, null);
        when(service.actor(farmId)).thenReturn(workerId);
        when(proposals.lockOwned(farmId, workerId, proposalId)).thenReturn(row);
        when(proposals.markExecutionExpired(proposalId)).thenReturn(true);

        new AgentActionExecutionAudit(service, proposals, new SharedProposalLifecycle(proposals, mock(AgentActionToolRegistry.class)))
                .recordExpiry(farmId, proposalId);

        verify(proposals).appendEvent(proposalId, workerId, "EXEC_EXPIRE");
    }
}
