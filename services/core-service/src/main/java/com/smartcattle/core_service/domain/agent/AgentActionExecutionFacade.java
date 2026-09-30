package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos.ProposalResponse;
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
        } catch (AgentActionProposalExpiredException exception) {
            try {
                audit.recordExpiry(farmId, proposalId);
            } catch (AgentActionProposalNotFoundException | AppException ignored) {
                // Access may have changed between execution and the audit retry.
            } catch (RuntimeException auditFailure) {
                log.warn("Agent execution expiry audit unavailable");
            }
            throw exception;
        } catch (AppException exception) {
            try {
                audit.recordFailure(farmId, proposalId, exception.getErrorCode());
            } catch (AgentActionProposalNotFoundException | AppException ignored) {
                // Invalid headers and revoked memberships have no owned proposal to audit.
            } catch (RuntimeException auditFailure) {
                log.warn("Agent execution failure audit unavailable");
            }
            throw exception;
        } catch (AgentActionProposalNotFoundException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            try {
                audit.recordFailure(farmId, proposalId, ErrorCode.INTERNAL_SERVER_ERROR);
            } catch (AgentActionProposalNotFoundException | AppException ignored) {
                // No owned, executable proposal remains for this request.
            } catch (RuntimeException auditFailure) {
                log.warn("Agent execution failure audit unavailable");
            }
            throw exception;
        }
    }
}
