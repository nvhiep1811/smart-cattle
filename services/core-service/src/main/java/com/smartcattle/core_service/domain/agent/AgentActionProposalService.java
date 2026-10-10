package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos.CreateRequest;
import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos.ExecutionResult;
import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos.ProposalResponse;
import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos.TargetResource;
import com.smartcattle.core_service.domain.agent.AgentActionProposalRepository.ProposalRow;
import com.smartcattle.core_service.domain.agent.AgentActionDraftService.Admission;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import java.util.UUID;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AgentActionProposalService {
    private final TenantAccessPolicy access;
    private final AgentConversationRepository conversations;
    private final AgentActionProposalRepository proposals;
    private final CareScheduleProposalPolicy policy;
    private final AgentActionToolRegistry registry;
    private final SubscriptionFeatureGuard features;

    private final boolean actionsEnabled;

    public AgentActionProposalService(TenantAccessPolicy access, AgentConversationRepository conversations,
                                      AgentActionProposalRepository proposals, CareScheduleProposalPolicy policy,
                                      AgentActionToolRegistry registry,
                                      SubscriptionFeatureGuard features,
                                      @Value("${APP_AGENT_ACTIONS_ENABLED:false}") boolean actionsEnabled) {
        this.access = access;
        this.conversations = conversations;
        this.proposals = proposals;
        this.policy = policy;
        this.registry = registry;
        this.features = features;
        this.actionsEnabled = actionsEnabled;
    }

    public void ensureEnabled() {
        if (!actionsEnabled) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE,
                "Agent actions are not available yet");
    }

    @Transactional
    public ProposalResponse create(UUID farmId, UUID conversationId, CreateRequest request) {
        return createCareProposal(farmId, conversationId, request, null);
    }

    // Called only inside the draft persistence transaction with a server-issued admission.
    ProposalResponse createAdmittedDraft(UUID farmId, UUID conversationId, CreateRequest request, Admission admission) {
        return createCareProposal(farmId, conversationId, request, Objects.requireNonNull(admission));
    }

    private ProposalResponse createCareProposal(UUID farmId, UUID conversationId, CreateRequest request, Admission admission) {
        UUID actorId = owner(farmId);
        conversations.get(farmId, actorId, conversationId);
        policy.validate(farmId, request);
        if (admission == null) features.requireCapability(farmId, Capability.AI_AGENT);
        else admission.requireFor(farmId, actorId, conversationId);
        CreateRequest normalized = new CreateRequest(request.barnId(), request.cattleId(),
                request.taskContent().trim(), request.scheduledAt(), request.priority(),
                request.assignedMembershipId(), request.durationMinutes());
        return response(proposals.create(farmId, actorId, conversationId, normalized));
    }

    @Transactional
    public ProposalResponse createTyped(UUID farmId, UUID conversationId, String toolName,
                                        AgentActionToolRegistry.ValidatedAction action) {
        return createTypedProposal(farmId, conversationId, toolName, action, null);
    }

    ProposalResponse createTypedAdmittedDraft(UUID farmId, UUID conversationId, String toolName,
            AgentActionToolRegistry.ValidatedAction action, Admission admission) {
        return createTypedProposal(farmId, conversationId, toolName, action, Objects.requireNonNull(admission));
    }

    private ProposalResponse createTypedProposal(UUID farmId, UUID conversationId, String toolName,
            AgentActionToolRegistry.ValidatedAction action, Admission admission) {
        UUID actorId = actor(farmId);
        conversations.get(farmId, actorId, conversationId);
        AgentActionToolRegistry.ValidatedAction current = registry.validateStored(
                farmId, actorId, toolName, action.command());
        if (!current.targetKind().equals(action.targetKind())
                || !current.targetId().equals(action.targetId())) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Action target changed before proposal creation");
        }
        if (admission == null) features.requireCapability(farmId, Capability.AI_AGENT);
        else admission.requireFor(farmId, actorId, conversationId);
        return response(proposals.createTyped(farmId, actorId, conversationId, toolName,
                current.targetKind(), current.targetId(), current.command()));
    }

    @Transactional(readOnly = true)
    public ProposalResponse get(UUID farmId, UUID proposalId) {
        ProposalRow row = proposals.findOwned(farmId, actor(farmId), proposalId);
        requireToolRole(farmId, row);
        return response(row);
    }

    @Transactional(noRollbackFor = AgentActionProposalExpiredException.class)
    public ProposalResponse confirm(UUID farmId, UUID proposalId) {
        UUID actorId = actor(farmId);
        ProposalRow row = proposals.lockOwned(farmId, actorId, proposalId);
        requireToolRole(farmId, row);
        if ("CONFIRMED_PENDING_EXECUTION".equals(row.confirmationStatus())) return response(row);
        if (!"PENDING".equals(row.confirmationStatus())) throw conflict();
        if (row.expired()) {
            expire(row, actorId);
            throw new AgentActionProposalExpiredException();
        }
        registry.validateStored(row, actorId);
        features.requireCapability(farmId, Capability.AI_AGENT);
        if (!proposals.trySetDecisionStatus(row.id(), "CONFIRMED_PENDING_EXECUTION")) {
            expire(row, actorId);
            throw new AgentActionProposalExpiredException();
        }
        proposals.appendEvent(row.id(), actorId, "CONFIRM");
        return response(proposals.findOwned(farmId, actorId, row.id()));
    }

    @Transactional(noRollbackFor = AgentActionProposalExpiredException.class)
    public ProposalResponse reject(UUID farmId, UUID proposalId) {
        UUID actorId = actor(farmId);
        ProposalRow row = proposals.lockOwned(farmId, actorId, proposalId);
        requireToolRole(farmId, row);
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

    UUID actor(UUID farmId) {
        ensureEnabled();
        if (farmId == null) throw new AppException(ErrorCode.INVALID_INPUT, "X-Farm-Id is required");
        return access.require(farmId, false).getUser().getId();
    }

    void requireToolRole(UUID farmId, ProposalRow row) {
        switch (row.toolName()) {
            case "care_schedule.create", "feeding_schedule.create", "vaccination_schedule.create",
                    "work_task.create", "sale_plan.create" -> owner(farmId);
            case "feeding_log.create", "care_record.create", "vaccination_record.create" -> actor(farmId);
            default -> throw new AppException(ErrorCode.INVALID_INPUT, "Unknown action tool");
        }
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
                ? new ExecutionResult(resultType(row.toolName()), row.resultResourceId(), row.executedAt()) : null;
        return new ProposalResponse(row.id(), row.conversationId(), row.farmId(), row.toolName(),
                new TargetResource(row.targetKind(), row.targetId()), row.proposedChanges().payload(), status,
                executionStatus, row.expiresAt(), row.auditReference(), result);
    }

    private String resultType(String toolName) {
        return switch (toolName) {
            case "care_schedule.create" -> "CARE_SCHEDULE";
            case "feeding_schedule.create" -> "FEEDING_SCHEDULE";
            case "vaccination_schedule.create" -> "VACCINATION_SCHEDULE";
            case "work_task.create" -> "WORK_TASK";
            case "sale_plan.create" -> "SALE_PLAN";
            case "feeding_log.create" -> "FEEDING_LOG";
            case "care_record.create" -> "CARE_RECORD";
            case "vaccination_record.create" -> "VACCINATION_RECORD";
            default -> throw new AppException(ErrorCode.INVALID_INPUT, "Unknown action tool");
        };
    }
}
