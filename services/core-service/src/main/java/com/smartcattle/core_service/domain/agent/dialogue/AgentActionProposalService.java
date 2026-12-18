package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.domain.business_tool.api.ValidatedAction;

import com.smartcattle.core_service.domain.business_tool.execution.BusinessActionRegistry;
import com.smartcattle.core_service.domain.business_tool.execution.CareScheduleProposalPolicy;

import com.smartcattle.core_service.domain.business_tool.api.CattleActionPayloads;
import com.smartcattle.core_service.domain.business_tool.proposal.ProposalExpiredException;
import com.smartcattle.core_service.domain.business_tool.api.ProposalDrafts;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.CreateRequest;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.ExecutionResult;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.ProposalResponse;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.TargetResource;
import com.smartcattle.core_service.domain.business_tool.api.ProposalSnapshot;
import com.smartcattle.core_service.domain.agent.dialogue.AgentActionDraftService.Admission;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import com.smartcattle.core_service.domain.business_tool.api.HumanProposalDecisions;
import java.util.List;
import java.util.UUID;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AgentActionProposalService {
    private final TenantAccessPolicy access;
    private final AgentConversationRepository conversations;
    private final ProposalDrafts proposals;
    private final CareScheduleProposalPolicy policy;
    private final BusinessActionRegistry registry;
    private final SubscriptionFeatureGuard features;
    private final HumanProposalDecisions lifecycle;
    private final FarmCommandGuard commandGuard;
    private final FarmSubscriptionAccess farmLifecycle;

    private final boolean actionsEnabled;

    public AgentActionProposalService(TenantAccessPolicy access, AgentConversationRepository conversations,
                                      ProposalDrafts proposals, CareScheduleProposalPolicy policy,
                                      BusinessActionRegistry registry,
                                      SubscriptionFeatureGuard features,
                                      HumanProposalDecisions lifecycle,
                                      FarmCommandGuard commandGuard, FarmSubscriptionAccess farmLifecycle,
                                      @Value("${APP_AGENT_ACTIONS_ENABLED:false}") boolean actionsEnabled) {
        this.access = access;
        this.conversations = conversations;
        this.proposals = proposals;
        this.policy = policy;
        this.registry = registry;
        this.features = features;
        this.lifecycle = lifecycle;
        this.commandGuard = commandGuard;
        this.farmLifecycle = farmLifecycle;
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
        if (admission == null) {
            actorId = commandGuard.lock(farmId, true);
            farmLifecycle.requireWriteAdmission(farmId);
        }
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
                                        ValidatedAction action) {
        return createTypedProposal(farmId, conversationId, toolName, action, null);
    }

    ProposalResponse createTypedAdmittedDraft(UUID farmId, UUID conversationId, String toolName,
            ValidatedAction action, Admission admission) {
        return createTypedProposal(farmId, conversationId, toolName, action, Objects.requireNonNull(admission));
    }

    private ProposalResponse createTypedProposal(UUID farmId, UUID conversationId, String toolName,
            ValidatedAction action, Admission admission) {
        boolean ownerOnly = AgentProposalToolRoles.ownerOnly(toolName);
        UUID actorId = ownerOnly ? owner(farmId) : actor(farmId);
        if (admission == null) {
            actorId = commandGuard.lock(farmId, ownerOnly);
            farmLifecycle.requireWriteAdmission(farmId);
        }
        conversations.get(farmId, actorId, conversationId);
        ValidatedAction current = registry.validateCommand(
                farmId, actorId, toolName, action.command());
        if (!current.targetKind().equals(action.targetKind())
                || !current.targetId().equals(action.targetId())) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Action target changed before proposal creation");
        }
        if (admission == null) features.requireCapability(farmId, Capability.AI_AGENT);
        else admission.requireFor(farmId, actorId, conversationId);
        return response(proposals.createTyped(farmId, actorId, conversationId, toolName, current));
    }

    @Transactional(readOnly = true)
    public ProposalResponse get(UUID farmId, UUID proposalId) {
        ProposalSnapshot row = proposals.findOwned(farmId, actor(farmId), proposalId);
        requireToolRole(farmId, row);
        return response(row);
    }

    @Transactional(noRollbackFor = ProposalExpiredException.class)
    public ProposalResponse confirm(UUID farmId, UUID proposalId) {
        UUID actorId = actor(farmId);
        ProposalSnapshot row = proposals.lockOwned(farmId, actorId, proposalId);
        requireToolRole(farmId, row);
        lifecycle.confirm(row, actorId, () -> features.requireCapability(farmId, Capability.AI_AGENT));
        return response(proposals.findOwned(farmId, actorId, row.id()));
    }

    @Transactional(noRollbackFor = ProposalExpiredException.class)
    public ProposalResponse reject(UUID farmId, UUID proposalId) {
        UUID actorId = actor(farmId);
        ProposalSnapshot row = proposals.lockOwned(farmId, actorId, proposalId);
        requireToolRole(farmId, row);
        lifecycle.reject(row, actorId);
        return response(proposals.findOwned(farmId, actorId, row.id()));
    }

    /** Must hold this lock through creation of the replacement or recording the clarification. */
    ProposalSnapshot lockEditable(UUID farmId, UUID conversationId, UUID proposalId) {
        UUID actorId = actor(farmId);
        ProposalSnapshot row = proposals.lockOwned(farmId, actorId, proposalId);
        requireToolRole(farmId, row);
        if (!conversationId.equals(row.conversationId()) || !"PENDING".equals(row.confirmationStatus()) || row.expired()) {
            throw new AppException(ErrorCode.CONFLICT, "The proposal is no longer editable");
        }
        return row;
    }

    void supersede(ProposalSnapshot original, String replacementTool) {
        if (!original.toolName().equals(replacementTool)) {
            throw new AppException(ErrorCode.CONFLICT, "The proposal tool changed");
        }
        lifecycle.reject(original, original.createdBy());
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

    boolean isOwner(UUID farmId) {
        ensureEnabled();
        if (farmId == null) throw new AppException(ErrorCode.INVALID_INPUT, "X-Farm-Id is required");
        return access.require(farmId, false).getFarmRole() == FarmRole.FARM_OWNER;
    }

    void requireToolRole(UUID farmId, ProposalSnapshot row) {
        if (AgentProposalToolRoles.ownerOnly(row.toolName())) owner(farmId);
        else actor(farmId);
    }

    ProposalResponse response(ProposalSnapshot row) {
        boolean superseded = "REJECTED".equals(row.confirmationStatus())
                && conversations.supersededProposals(row.farmId(), row.createdBy(), List.of(row.id())).contains(row.id());
        return response(row, superseded);
    }

    ProposalResponse response(ProposalSnapshot row, boolean superseded) {
        String status = "PENDING".equals(row.confirmationStatus()) && row.expired()
                ? "EXPIRED" : row.confirmationStatus();
        String executionStatus = "CONFIRMED_PENDING_EXECUTION".equals(status)
                && "NOT_EXECUTED".equals(row.executionStatus()) && row.expired()
                ? "EXPIRED" : row.executionStatus();
        ExecutionResult result = "SUCCEEDED".equals(row.executionStatus())
                ? new ExecutionResult(resultType(row.toolName()), row.resultResourceId(), row.executedAt()) : null;
        return new ProposalResponse(row.id(), row.conversationId(), row.farmId(), row.toolName(),
                new TargetResource(row.targetKind(), row.targetId()), CattleActionPayloads.supports(row.toolName())
                        ? CattleActionPayloads.preview(row.proposedChanges(), row.executionBasis()) : row.proposedChanges().payload(), status,
                executionStatus, row.expiresAt(), row.auditReference(), result, superseded);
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
            case "growth_record.create" -> "GROWTH_RECORD";
            case "cattle_movement.create" -> "CATTLE_MOVEMENT";
            default -> throw new AppException(ErrorCode.INVALID_INPUT, "Unknown action tool");
        };
    }
}
