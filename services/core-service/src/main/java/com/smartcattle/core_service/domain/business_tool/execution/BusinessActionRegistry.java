package com.smartcattle.core_service.domain.business_tool.execution;

import com.smartcattle.core_service.domain.business_tool.api.ValidatedAction;

import com.smartcattle.core_service.domain.business_tool.execution.ActualRecordTools;
import com.smartcattle.core_service.domain.business_tool.execution.CareScheduleProposalPolicy;
import com.smartcattle.core_service.domain.business_tool.execution.CattleActionTools;
import com.smartcattle.core_service.domain.business_tool.execution.SalePlanActionTool;
import com.smartcattle.core_service.domain.business_tool.execution.ScheduleActionTools;

import com.smartcattle.core_service.domain.business_tool.api.BusinessActionCommand;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads;
import com.smartcattle.core_service.domain.business_tool.api.CattleActionPayloads;
import com.smartcattle.core_service.domain.business_tool.proposal.ActionPayloadCodec;
import com.smartcattle.core_service.domain.business_tool.proposal.ProposalRepository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.CreateRequest;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.ExecutionResult;
import com.smartcattle.core_service.domain.business_tool.api.ProposalSnapshot;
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
@Component("agentActionToolRegistry")
@RequiredArgsConstructor
public class BusinessActionRegistry {
    private final ActionPayloadCodec input;
    private final TenantAccessPolicy access;
    private final CareScheduleProposalPolicy carePolicy;
    private final CareService care;
    private final ScheduleActionTools schedules;
    private final SalePlanActionTool salePlans;
    private final ActualRecordTools actualRecords;
    private final CattleActionTools cattleActions;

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

    @Transactional
    public ValidatedAction validateStored(UUID farmId, UUID actorId, String toolName, JsonNode payload) {
        return validateStored(farmId, actorId, toolName, input.parseStored(toolName, payload));
    }

    /** Typed application entry point; unlike a JsonNode payload, this is already a closed command. */
    @Transactional
    public ValidatedAction validateCommand(UUID farmId, UUID actorId, String toolName, BusinessActionCommand command) {
        return validateStored(farmId, actorId, toolName, command);
    }

    ValidatedAction validateStored(UUID farmId, UUID actorId, String toolName, BusinessActionCommand command) {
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

    private ValidatedAction validateContent(UUID farmId, String toolName, BusinessActionCommand command) {
        if ("growth_record.create".equals(toolName) && command instanceof BusinessActionCommand.GrowthRecord growth) {
            return cattleActions.validateGrowth(farmId, growth.payload());
        }
        if ("cattle_movement.create".equals(toolName) && command instanceof BusinessActionCommand.CattleMovement movement) {
            return cattleActions.validateMovement(farmId, movement.payload());
        }
        if ("work_task.create".equals(toolName)
                && command instanceof BusinessActionCommand.WorkTask workCommand) {
            return schedules.validateWork(farmId, workCommand.payload());
        }
        if ("feeding_schedule.create".equals(toolName)
                && command instanceof BusinessActionCommand.FeedingSchedule feedingCommand) {
            return schedules.validateFeeding(farmId, feedingCommand.payload());
        }
        if ("vaccination_schedule.create".equals(toolName)
                && command instanceof BusinessActionCommand.VaccinationSchedule vaccinationCommand) {
            return schedules.validateVaccination(farmId, vaccinationCommand.payload());
        }
        if ("sale_plan.create".equals(toolName)
                && command instanceof BusinessActionCommand.SalePlan saleCommand) {
            return salePlans.validate(farmId, saleCommand.payload());
        }
        if ("care_record.create".equals(toolName)
                && command instanceof BusinessActionCommand.CareRecord careRecordCommand) {
            return actualRecords.validateCare(farmId, careRecordCommand.payload());
        }
        if ("feeding_log.create".equals(toolName)
                && command instanceof BusinessActionCommand.FeedingLog feedingLogCommand) {
            return actualRecords.validateFeeding(farmId, feedingLogCommand.payload());
        }
        if ("vaccination_record.create".equals(toolName)
                && command instanceof BusinessActionCommand.VaccinationRecord vaccinationRecordCommand) {
            return actualRecords.validateVaccination(farmId, vaccinationRecordCommand.payload());
        }
        if ("care_schedule.create".equals(toolName)
                && command instanceof BusinessActionCommand.CareSchedule careCommand) {
            CreateRequest request = careCommand.payload();
            carePolicy.validate(farmId, request);
            return new ValidatedAction(command, request.barnId() != null ? "BARN" : "CATTLE",
                    request.barnId() != null ? request.barnId() : request.cattleId(), request);
        }
        throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Action tool is not executable yet");
    }

    public ValidatedAction validateStored(ProposalSnapshot row, UUID actorId) {
        ValidatedAction action = validateStored(row.farmId(), actorId, row.toolName(), row.proposedChanges());
        if (!action.targetKind().equals(row.targetKind()) || !action.targetId().equals(row.targetId())) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Proposal target does not match its payload");
        }
        // Compare only. Never replace/rebase the persisted preview when state changes.
        if (CattleActionPayloads.supports(row.toolName())
                && (row.executionBasis() == null || !Objects.equals(row.executionBasis(), action.executionBasis()))) {
            throw new AppException(ErrorCode.CONFLICT, "Cattle state changed; create and review a new proposal");
        }
        return action;
    }

    public ExecutionResult execute(UUID farmId, UUID proposalId, ValidatedAction action) {
        if (action.command() instanceof BusinessActionCommand.GrowthRecord growth) {
            return cattleActions.executeGrowth(farmId, proposalId, growth.payload());
        }
        if (action.command() instanceof BusinessActionCommand.CattleMovement movement) {
            return cattleActions.executeMovement(farmId, proposalId, movement.payload());
        }
        if (action.command() instanceof BusinessActionCommand.WorkTask workCommand) {
            return schedules.executeWork(farmId, proposalId, workCommand.payload());
        }
        if (action.command() instanceof BusinessActionCommand.FeedingSchedule feedingCommand) {
            return schedules.executeFeeding(farmId, proposalId, feedingCommand.payload());
        }
        if (action.command() instanceof BusinessActionCommand.VaccinationSchedule vaccinationCommand) {
            return schedules.executeVaccination(farmId, proposalId, vaccinationCommand.payload());
        }
        if (action.command() instanceof BusinessActionCommand.SalePlan saleCommand) {
            return salePlans.execute(farmId, proposalId, saleCommand.payload());
        }
        if (action.command() instanceof BusinessActionCommand.CareRecord careRecordCommand) {
            return actualRecords.executeCare(farmId, proposalId, careRecordCommand.payload());
        }
        if (action.command() instanceof BusinessActionCommand.FeedingLog feedingLogCommand) {
            return actualRecords.executeFeeding(farmId, proposalId, feedingLogCommand.payload());
        }
        if (action.command() instanceof BusinessActionCommand.VaccinationRecord vaccinationRecordCommand) {
            return actualRecords.executeVaccination(farmId, proposalId, vaccinationRecordCommand.payload());
        }
        if (!(action.command() instanceof BusinessActionCommand.CareSchedule careCommand)) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Action tool is not executable yet");
        }
        CreateRequest request = careCommand.payload();
        ScheduleRequest schedule = new ScheduleRequest(request.barnId(), request.cattleId(),
                request.taskContent(), request.scheduledAt(), request.priority(), request.assignedMembershipId(), request.durationMinutes());
        CareSchedule created = care.createSchedule(farmId, "agent-proposal:" + proposalId, schedule);
        return new ExecutionResult("CARE_SCHEDULE", created.id(), created.createdAt());
    }
}
