package com.smartcattle.core_service.domain.business_tool.execution;

import com.smartcattle.core_service.domain.business_tool.api.ValidatedAction;

import com.smartcattle.core_service.domain.business_tool.execution.BusinessActionRegistry;

import com.smartcattle.core_service.domain.business_tool.api.BusinessActionCommand;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.ExecutionResult;
import com.smartcattle.core_service.domain.operations.care.CareDtos.CareRecord;
import com.smartcattle.core_service.domain.operations.care.CareDtos.CareSchedule;
import com.smartcattle.core_service.domain.operations.care.CareDtos.RecordRequest;
import com.smartcattle.core_service.domain.operations.care.CareService;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedLog;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedStatus;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedType;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.LogRequest;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.ScheduleStatus;
import com.smartcattle.core_service.domain.operations.feed.FeedService;
import com.smartcattle.core_service.domain.operations.shared.OperationsPolicy;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.TargetStatus;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationRecord;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationSchedule;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationTarget;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationService;
import jakarta.validation.Validator;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component("agentActualRecordTools")
@RequiredArgsConstructor
public class ActualRecordTools {
    private final CareService care;
    private final FeedService feed;
    private final VaccinationService vaccination;
    private final OperationsRepository repository;
    private final OperationsPolicy policy;
    private final Validator validator;

    ValidatedAction validateCare(UUID farmId, RecordRequest request) {
        if (request == null || !validator.validate(request).isEmpty()) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid care record");
        }
        policy.scope(farmId, request.barnId(), request.cattleId(), true);
        policy.actual(request.performedAt());
        if (request.scheduleId() != null) {
            CareSchedule schedule = care.getSchedule(farmId, request.scheduleId());
            OperationsPolicy.available(schedule.status() == ScheduleStatus.PLANNED
                    || schedule.status() == ScheduleStatus.IN_PROGRESS, "Care schedule is not active");
            OperationsPolicy.valid(Objects.equals(schedule.barnId(), request.barnId())
                    && Objects.equals(schedule.cattleId(), request.cattleId()), "Care schedule scope mismatch");
            OperationsPolicy.valid(!request.performedAt().isBefore(schedule.scheduledAt()),
                    "Result cannot precede occurrence");
            policy.assignee(farmId, schedule.assignedMembershipId());
        }
        return new ValidatedAction(new BusinessActionCommand.CareRecord(request),
                request.barnId() == null ? "CATTLE" : "BARN",
                request.barnId() == null ? request.cattleId() : request.barnId(), request);
    }

    ExecutionResult executeCare(UUID farmId, UUID proposalId, RecordRequest request) {
        CareRecord created = care.createRecord(farmId, "agent-proposal:" + proposalId, request);
        return new ExecutionResult("CARE_RECORD", created.id(), created.createdAt());
    }

    ValidatedAction validateFeeding(UUID farmId, LogRequest request) {
        if (request == null || !validator.validate(request).isEmpty()) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid feeding log");
        }
        policy.scope(farmId, request.barnId(), request.productionBatchId(), false);
        policy.actual(request.fedAt());
        FeedType feedType = feed.getType(farmId, request.feedTypeId());
        OperationsPolicy.available(feedType.status() == FeedStatus.ACTIVE, "Feed type is inactive");
        if (request.scheduleId() != null) {
            feed.validateScheduledLog(farmId,request);
        } else {
            OperationsPolicy.valid(request.occurrenceAt() == null, "Direct feeding has no occurrence");
        }
        return new ValidatedAction(new BusinessActionCommand.FeedingLog(request),
                request.barnId() == null ? "PRODUCTION_BATCH" : "BARN",
                request.barnId() == null ? request.productionBatchId() : request.barnId(), request);
    }

    ExecutionResult executeFeeding(UUID farmId, UUID proposalId, LogRequest request) {
        FeedLog created = feed.createLog(farmId, "agent-proposal:" + proposalId, request);
        return new ExecutionResult("FEEDING_LOG", created.id(), created.createdAt());
    }

    ValidatedAction validateVaccination(UUID farmId,
            VaccinationDtos.RecordRequest request) {
        if (request == null || !validator.validate(request).isEmpty()) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid vaccination record");
        }
        OperationsPolicy.valid((request.scheduleId() == null) == (request.targetId() == null),
                "Schedule and target must be supplied together");
        policy.scope(farmId, null, request.cattleId(), true);
        policy.actual(request.vaccinatedAt());
        if (request.scheduleId() != null) {
            VaccinationSchedule schedule = vaccination.getSchedule(farmId, request.scheduleId());
            OperationsPolicy.available(schedule.status() != VaccinationDtos.ScheduleStatus.CANCELLED,
                    "Vaccination schedule is cancelled");
            VaccinationTarget target = repository.getVaccinationTarget(farmId, request.targetId());
            OperationsPolicy.valid(target.scheduleId().equals(request.scheduleId())
                    && target.cattleId().equals(request.cattleId()), "Vaccination target mismatch");
            OperationsPolicy.available(target.selected()
                    && (target.status() == TargetStatus.PENDING || target.status() == TargetStatus.POSTPONED),
                    "Vaccination target is not pending");
            OperationsPolicy.valid(schedule.vaccineName().equals(request.vaccineName().trim()),
                    "Vaccine must match schedule");
        }
        return new ValidatedAction(new BusinessActionCommand.VaccinationRecord(request),
                "CATTLE", request.cattleId(), request);
    }

    ExecutionResult executeVaccination(UUID farmId, UUID proposalId,
            VaccinationDtos.RecordRequest request) {
        VaccinationRecord created = vaccination.createRecord(farmId, "agent-proposal:" + proposalId, request);
        return new ExecutionResult("VACCINATION_RECORD", created.id(), created.createdAt());
    }
}
