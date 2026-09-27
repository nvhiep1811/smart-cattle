package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos.CreateRequest;
import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos.ExecutionResult;
import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos.ProposalResponse;
import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos.TargetResource;
import com.smartcattle.core_service.domain.agent.AgentActionProposalRepository.ProposalRow;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AgentActionProposalService {
    private final TenantAccessPolicy access;
    private final AgentConversationRepository conversations;
    private final AgentActionProposalRepository proposals;
    private final CareScheduleProposalPolicy policy;

    private final boolean actionsEnabled;

    public AgentActionProposalService(TenantAccessPolicy access, AgentConversationRepository conversations,
                                      AgentActionProposalRepository proposals, CareScheduleProposalPolicy policy,
                                      @Value("${APP_AGENT_ACTIONS_ENABLED:false}") boolean actionsEnabled) {
        this.access = access;
        this.conversations = conversations;
        this.proposals = proposals;
        this.policy = policy;
        this.actionsEnabled = actionsEnabled;
    }

    public void ensureEnabled() {
        if (!actionsEnabled) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE,
                "Agent actions are not available yet");
    }

    @Transactional
    public ProposalResponse create(UUID farmId, UUID conversationId, CreateRequest request) {
        UUID actorId = owner(farmId);
        conversations.get(farmId, actorId, conversationId);
        policy.validate(farmId, request);
        CreateRequest normalized = new CreateRequest(request.barnId(), request.cattleId(),
                request.taskContent().trim(), request.scheduledAt(), request.priority(),
                request.assignedMembershipId());
        return response(proposals.create(farmId, actorId, conversationId, normalized));
    }

    @Transactional(readOnly = true)
    public ProposalResponse get(UUID farmId, UUID proposalId) {
        return response(proposals.findOwned(farmId, owner(farmId), proposalId));
    }

    @Transactional(noRollbackFor = AgentActionProposalExpiredException.class)
    public ProposalResponse confirm(UUID farmId, UUID proposalId) {
        UUID actorId = owner(farmId);
        ProposalRow row = proposals.lockOwned(farmId, actorId, proposalId);
        if ("CONFIRMED_PENDING_EXECUTION".equals(row.confirmationStatus())) return response(row);
        if (!"PENDING".equals(row.confirmationStatus())) throw conflict();
        if (row.expired()) {
            expire(row, actorId);
            throw new AgentActionProposalExpiredException();
        }
        policy.validate(farmId, row.proposedChanges());
        if (!proposals.trySetDecisionStatus(row.id(), "CONFIRMED_PENDING_EXECUTION")) {
            expire(row, actorId);
            throw new AgentActionProposalExpiredException();
        }
        proposals.appendEvent(row.id(), actorId, "CONFIRM");
        return response(proposals.findOwned(farmId, actorId, row.id()));
    }

    @Transactional(noRollbackFor = AgentActionProposalExpiredException.class)
    public ProposalResponse reject(UUID farmId, UUID proposalId) {
        UUID actorId = owner(farmId);
        ProposalRow row = proposals.lockOwned(farmId, actorId, proposalId);
        if ("REJECTED".equals(row.confirmationStatus())) return response(row);
        if (!"PENDING".equals(row.confirmationStatus())) throw conflict();
        if (row.expired()) {
            expire(row, actorId);
            throw new AgentActionProposalExpiredException();
        }
        if (!proposals.trySetDecisionStatus(row.id(), "REJECTED")) {
            expire(row, actorId);
            throw new AgentActionProposalExpiredException();
        }
        proposals.appendEvent(row.id(), actorId, "REJECT");
        return response(proposals.findOwned(farmId, actorId, row.id()));
    }

    UUID owner(UUID farmId) {
        ensureEnabled();
        if (farmId == null) throw new AppException(ErrorCode.INVALID_INPUT, "X-Farm-Id is required");
        return access.require(farmId, true).getUser().getId();
    }

    private void expire(ProposalRow row, UUID actorId) {
        proposals.setStatus(row.id(), "EXPIRED");
        proposals.appendEvent(row.id(), actorId, "EXPIRE");
    }

    private AppException conflict() {
        return new AppException(ErrorCode.CONFLICT, "Proposal decision conflicts with current state");
    }

    ProposalResponse response(ProposalRow row) {
        String status = "PENDING".equals(row.confirmationStatus()) && row.expired()
                ? "EXPIRED" : row.confirmationStatus();
        String executionStatus = "CONFIRMED_PENDING_EXECUTION".equals(status)
                && "NOT_EXECUTED".equals(row.executionStatus()) && row.expired()
                ? "EXPIRED" : row.executionStatus();
        ExecutionResult result = "SUCCEEDED".equals(row.executionStatus())
                ? new ExecutionResult("CARE_SCHEDULE", row.resultResourceId(), row.executedAt()) : null;
        return new ProposalResponse(row.id(), row.conversationId(), row.farmId(), "care_schedule.create",
                new TargetResource(row.targetKind(), row.targetId()), row.proposedChanges(), status,
                executionStatus, row.expiresAt(), row.auditReference(), result);
    }
}
