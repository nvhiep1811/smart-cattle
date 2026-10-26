package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads;
import com.smartcattle.core_service.domain.business_tool.proposal.ProposalExpiredException;
import com.smartcattle.core_service.domain.business_tool.proposal.ProposalNotFoundException;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.ProposalResponse;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@Slf4j
@RequiredArgsConstructor
public class AgentActionExecutionFacade {
    private final AgentActionExecutionTx transaction;
    private final AgentActionExecutionAudit audit;

    public ProposalResponse execute(UUID farmId, UUID proposalId) {
        try {
            return transaction.execute(farmId, proposalId);
        } catch (ProposalExpiredException exception) {
            try {
                audit.recordExpiry(farmId, proposalId);
            } catch (ProposalNotFoundException | AppException ignored) {
                // Access may have changed between execution and the audit retry.
            } catch (RuntimeException auditFailure) {
                log.warn("Agent execution expiry audit unavailable");
            }
            throw exception;
        } catch (AppException exception) {
            try {
                audit.recordFailure(farmId, proposalId, exception.getErrorCode());
            } catch (ProposalNotFoundException | AppException ignored) {
                // Invalid headers and revoked memberships have no owned proposal to audit.
            } catch (RuntimeException auditFailure) {
                log.warn("Agent execution failure audit unavailable");
            }
            throw exception;
        } catch (ProposalNotFoundException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            try {
                audit.recordFailure(farmId, proposalId, ErrorCode.INTERNAL_SERVER_ERROR);
            } catch (ProposalNotFoundException | AppException ignored) {
                // No owned, executable proposal remains for this request.
            } catch (RuntimeException auditFailure) {
                log.warn("Agent execution failure audit unavailable");
            }
            throw exception;
        }
    }
}
