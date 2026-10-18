package com.smartcattle.core_service.domain.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos.CreateRequest;
import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos.ExecutionResult;
import com.smartcattle.core_service.domain.agent.AgentActionProposalRepository.ProposalRow;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.RequesterSnapshot;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.operations.care.CareDtos.CareSchedule;
import com.smartcattle.core_service.domain.operations.care.CareDtos.ScheduleRequest;
import com.smartcattle.core_service.domain.operations.care.CareService;
import java.util.UUID;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** Fail-closed action dispatch. Each additional tool must supply validation and an executor. */
@Component
@RequiredArgsConstructor
public class AgentActionToolRegistry {
    private final AgentActionProposalInput input;
    private final TenantAccessPolicy access;
    private final CareScheduleProposalPolicy carePolicy;
    private final CareService care;
    private final AgentScheduleActionTools schedules;
    private final AgentSalePlanActionTool salePlans;
    private final AgentActualRecordTools actualRecords;
    private final AgentCattleActionTools cattleActions;
    private final AgentDraftSourcePolicy sourcePolicy;
    private final ObjectMapper providerJson;

    public record ValidatedAction(AgentActionCommand command, String targetKind,
                                  UUID targetId, Object preview, CattleActionProposalDtos.Basis executionBasis) {
        public ValidatedAction(AgentActionCommand command, String targetKind, UUID targetId, Object preview) {
            this(command, targetKind, targetId, preview, null);
        }
    }

    /** Proposal-only entry point. The source adapter supplies a server-issued Worker snapshot. */
    @Transactional
    public ValidatedAction validateForProposal(RequesterSnapshot requester, String toolName, JsonNode payload) {
        var member = access.require(requester.farmId(), false);
        if (member.getFarmRole() != FarmRole.FIELD_WORKER || !member.getUser().getId().equals(requester.userId())
                || !member.getId().equals(requester.membershipId()) || member.getVersion() != requester.membershipVersion()
                || member.getUser().getTokenVersion() != requester.tokenVersion())
            throw new AppException(ErrorCode.FORBIDDEN);
        return validateContent(requester.farmId(), toolName, input.parseStored(toolName, payload));
    }

    // Validation includes existing eligibility row locks; provider I/O has already finished.
    @Transactional
    public ValidatedAction validateDraft(UUID farmId, UUID actorId, String toolName,
                                         JsonNode payload, String sourceText) {
        if (!("work_task.create".equals(toolName) || "feeding_schedule.create".equals(toolName)
                || "vaccination_schedule.create".equals(toolName) || "sale_plan.create".equals(toolName)
                || "care_record.create".equals(toolName) || "feeding_log.create".equals(toolName)
                || "vaccination_record.create".equals(toolName) || CattleActionProposalDtos.supports(toolName))
                || payload == null || !payload.isObject()) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Action draft tool is not enabled yet");
        }
        try {
            sourcePolicy.validateTyped(sourceText, new AgentActionDraftChoice.ProposeTyped(
                    toolName, providerJson.readTree(payload.toString())));
        } catch (JsonProcessingException exception) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Action draft is invalid");
        }
        return validateStored(farmId, actorId, toolName, payload);
    }

    @Transactional
    public ValidatedAction validateStored(UUID farmId, UUID actorId, String toolName, JsonNode payload) {
        return validateStored(farmId, actorId, toolName, input.parseStored(toolName, payload));
    }

    ValidatedAction validateStored(UUID farmId, UUID actorId, String toolName, AgentActionCommand command) {
        UUID currentUser = access.require(farmId, false).getUser().getId();
        if (!currentUser.equals(actorId)) throw new AppException(ErrorCode.FORBIDDEN);
        if ("care_schedule.create".equals(toolName) || "work_task.create".equals(toolName)
                || "feeding_schedule.create".equals(toolName)
                || "vaccination_schedule.create".equals(toolName)
                || "sale_plan.create".equals(toolName) || "cattle_movement.create".equals(toolName)) {
            access.require(farmId, true);
        }
        return validateContent(farmId, toolName, command);
    }

    private ValidatedAction validateContent(UUID farmId, String toolName, AgentActionCommand command) {
        if ("growth_record.create".equals(toolName) && command instanceof AgentActionCommand.GrowthRecord growth) {
            return cattleActions.validateGrowth(farmId, growth.payload());
        }
        if ("cattle_movement.create".equals(toolName) && command instanceof AgentActionCommand.CattleMovement movement) {
            return cattleActions.validateMovement(farmId, movement.payload());
        }
        if ("work_task.create".equals(toolName)
                && command instanceof AgentActionCommand.WorkTask workCommand) {
            return schedules.validateWork(farmId, workCommand.payload());
        }
        if ("feeding_schedule.create".equals(toolName)
                && command instanceof AgentActionCommand.FeedingSchedule feedingCommand) {
            return schedules.validateFeeding(farmId, feedingCommand.payload());
        }
        if ("vaccination_schedule.create".equals(toolName)
                && command instanceof AgentActionCommand.VaccinationSchedule vaccinationCommand) {
            return schedules.validateVaccination(farmId, vaccinationCommand.payload());
        }
        if ("sale_plan.create".equals(toolName)
                && command instanceof AgentActionCommand.SalePlan saleCommand) {
            return salePlans.validate(farmId, saleCommand.payload());
        }
        if ("care_record.create".equals(toolName)
                && command instanceof AgentActionCommand.CareRecord careRecordCommand) {
            return actualRecords.validateCare(farmId, careRecordCommand.payload());
        }
        if ("feeding_log.create".equals(toolName)
                && command instanceof AgentActionCommand.FeedingLog feedingLogCommand) {
            return actualRecords.validateFeeding(farmId, feedingLogCommand.payload());
        }
        if ("vaccination_record.create".equals(toolName)
                && command instanceof AgentActionCommand.VaccinationRecord vaccinationRecordCommand) {
            return actualRecords.validateVaccination(farmId, vaccinationRecordCommand.payload());
        }
        if ("care_schedule.create".equals(toolName)
                && command instanceof AgentActionCommand.CareSchedule careCommand) {
            CreateRequest request = careCommand.payload();
            carePolicy.validate(farmId, request);
            return new ValidatedAction(command, request.barnId() != null ? "BARN" : "CATTLE",
                    request.barnId() != null ? request.barnId() : request.cattleId(), request);
        }
        throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Action tool is not executable yet");
    }

    public ValidatedAction validateStored(ProposalRow row, UUID actorId) {
        ValidatedAction action = validateStored(row.farmId(), actorId, row.toolName(), row.proposedChanges());
        if (!action.targetKind().equals(row.targetKind()) || !action.targetId().equals(row.targetId())) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Proposal target does not match its payload");
        }
        // Compare only. Never replace/rebase the persisted preview when state changes.
        if (CattleActionProposalDtos.supports(row.toolName())
                && (row.executionBasis() == null || !Objects.equals(row.executionBasis(), action.executionBasis()))) {
            throw new AppException(ErrorCode.CONFLICT, "Cattle state changed; create and review a new proposal");
        }
        return action;
    }

    public ExecutionResult execute(UUID farmId, UUID proposalId, ValidatedAction action) {
        if (action.command() instanceof AgentActionCommand.GrowthRecord growth) {
            return cattleActions.executeGrowth(farmId, proposalId, growth.payload());
        }
        if (action.command() instanceof AgentActionCommand.CattleMovement movement) {
            return cattleActions.executeMovement(farmId, proposalId, movement.payload());
        }
        if (action.command() instanceof AgentActionCommand.WorkTask workCommand) {
            return schedules.executeWork(farmId, proposalId, workCommand.payload());
        }
        if (action.command() instanceof AgentActionCommand.FeedingSchedule feedingCommand) {
            return schedules.executeFeeding(farmId, proposalId, feedingCommand.payload());
        }
        if (action.command() instanceof AgentActionCommand.VaccinationSchedule vaccinationCommand) {
            return schedules.executeVaccination(farmId, proposalId, vaccinationCommand.payload());
        }
        if (action.command() instanceof AgentActionCommand.SalePlan saleCommand) {
            return salePlans.execute(farmId, proposalId, saleCommand.payload());
        }
        if (action.command() instanceof AgentActionCommand.CareRecord careRecordCommand) {
            return actualRecords.executeCare(farmId, proposalId, careRecordCommand.payload());
        }
        if (action.command() instanceof AgentActionCommand.FeedingLog feedingLogCommand) {
            return actualRecords.executeFeeding(farmId, proposalId, feedingLogCommand.payload());
        }
        if (action.command() instanceof AgentActionCommand.VaccinationRecord vaccinationRecordCommand) {
            return actualRecords.executeVaccination(farmId, proposalId, vaccinationRecordCommand.payload());
        }
        if (!(action.command() instanceof AgentActionCommand.CareSchedule careCommand)) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Action tool is not executable yet");
        }
        CreateRequest request = careCommand.payload();
        ScheduleRequest schedule = new ScheduleRequest(request.barnId(), request.cattleId(),
                request.taskContent(), request.scheduledAt(), request.priority(), request.assignedMembershipId(), request.durationMinutes());
        CareSchedule created = care.createSchedule(farmId, "agent-proposal:" + proposalId, schedule);
        return new ExecutionResult("CARE_SCHEDULE", created.id(), created.createdAt());
    }
}
