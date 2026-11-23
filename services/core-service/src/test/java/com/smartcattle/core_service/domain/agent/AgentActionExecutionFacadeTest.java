package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.agent.dialogue.AgentActionExecutionAudit;
import com.smartcattle.core_service.domain.agent.dialogue.AgentActionExecutionFacade;
import com.smartcattle.core_service.domain.agent.dialogue.AgentActionExecutionTx;

import com.smartcattle.core_service.domain.business_tool.proposal.ProposalExpiredException;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentActionExecutionFacadeTest {
    @Test
    void auditStorageFailureNeverTurnsExecutionFailureIntoSuccess() {
        AgentActionExecutionTx transaction = mock(AgentActionExecutionTx.class);
        AgentActionExecutionAudit audit = mock(AgentActionExecutionAudit.class);
        AgentActionExecutionFacade facade = new AgentActionExecutionFacade(transaction, audit);
        UUID farmId = UUID.randomUUID();
        UUID proposalId = UUID.randomUUID();
        AppException original = new AppException(ErrorCode.CONFLICT, "Target became inactive");
        when(transaction.execute(farmId, proposalId)).thenThrow(original);
        doThrow(new DataAccessResourceFailureException("test DB failure"))
                .when(audit).recordFailure(farmId, proposalId, ErrorCode.CONFLICT);

        assertThatThrownBy(() -> facade.execute(farmId, proposalId)).isSameAs(original);
    }

    @Test
    void expiryAuditStorageFailureKeepsTheOriginalConflict() {
        AgentActionExecutionTx transaction = mock(AgentActionExecutionTx.class);
        AgentActionExecutionAudit audit = mock(AgentActionExecutionAudit.class);
        AgentActionExecutionFacade facade = new AgentActionExecutionFacade(transaction, audit);
        UUID farmId = UUID.randomUUID();
        UUID proposalId = UUID.randomUUID();
        ProposalExpiredException original = new ProposalExpiredException();
        when(transaction.execute(farmId, proposalId)).thenThrow(original);
        doThrow(new DataAccessResourceFailureException("test DB failure"))
                .when(audit).recordExpiry(farmId, proposalId);

        assertThatThrownBy(() -> facade.execute(farmId, proposalId)).isSameAs(original);
    }

    @Test
    void unexpectedExecutionFailureIsAuditedWithoutExposingDetails() {
        AgentActionExecutionTx transaction = mock(AgentActionExecutionTx.class);
        AgentActionExecutionAudit audit = mock(AgentActionExecutionAudit.class);
        AgentActionExecutionFacade facade = new AgentActionExecutionFacade(transaction, audit);
        UUID farmId = UUID.randomUUID();
        UUID proposalId = UUID.randomUUID();
        IllegalStateException original = new IllegalStateException("sensitive test detail");
        when(transaction.execute(farmId, proposalId)).thenThrow(original);

        assertThatThrownBy(() -> facade.execute(farmId, proposalId)).isSameAs(original);
        verify(audit).recordFailure(farmId, proposalId, ErrorCode.INTERNAL_SERVER_ERROR);
    }
}
