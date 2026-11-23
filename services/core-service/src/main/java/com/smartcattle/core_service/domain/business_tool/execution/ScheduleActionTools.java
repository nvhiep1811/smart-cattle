package com.smartcattle.core_service.domain.business_tool.execution;

import com.smartcattle.core_service.domain.business_tool.api.ValidatedAction;


import com.smartcattle.core_service.domain.business_tool.api.BusinessActionCommand;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.ExecutionResult;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedSchedule;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedStatus;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedType;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.Frequency;
import com.smartcattle.core_service.domain.operations.feed.FeedService;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.shared.OperationsPolicy;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.TargetScope;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationSchedule;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationRepository;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationService;
import com.smartcattle.core_service.domain.operations.work.WorkTask;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CreateRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskLifecycleService;
import com.smartcattle.core_service.domain.operations.work.WorkTaskRequestDecoder;
import com.smartcattle.core_service.domain.operations.work.WorkTimeService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Plan;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Rule;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Window;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SourceRef;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import java.util.UUID;
import java.util.HashSet;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import com.smartcattle.core_service.domain.business_tool.api.FeedingInCarePlan;
import com.smartcattle.core_service.domain.catalog.api.CatalogLookup;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BatchResponse;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanService;

@Component("agentScheduleActionTools")
@RequiredArgsConstructor
public class ScheduleActionTools {
    private final WorkTaskRequestDecoder workDecoder;
    private final WorkTaskLifecycleService workService;
    private final FeedService feedService;
    private final VaccinationRepository vaccinationRepository;
    private final VaccinationService vaccinationService;
    private final OperationsPolicy policy;
    private final OperationsClock clock;
    private final JsonMapper json;
    private final WorkTimeService times;
    private final CarePlanService carePlans;
    private final CatalogLookup catalog;

    ValidatedAction validateWork(UUID farmId, CreateRequest request) {
        CreateRequest canonical = workDecoder.create(json.readTree(json.writeValueAsString(request)));
        if (!canonical.equals(request)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Work task payload is not canonical");
        }
        OperationsPolicy.valid(canonical.scheduledAt().isAfter(clock.now()),
                "Work task must be scheduled in the future");
        policy.assignee(farmId, canonical.assignedMembershipId());
        times.assertAssignmentAvailable(new Plan(UUID.randomUUID(),farmId,
                new SourceRef(SourceType.STANDALONE,UUID.randomUUID()),canonical.assignedMembershipId(),null,
                canonical.scheduledAt().toLocalDate(),0,null,new Window(canonical.scheduledAt(),canonical.busyUntil())));
        return new ValidatedAction(new BusinessActionCommand.WorkTask(canonical),
                "FARM", farmId, canonical);
    }

    ExecutionResult executeWork(UUID farmId, UUID proposalId, CreateRequest request) {
        WorkTask created = workService.create(farmId, "agent-proposal:" + proposalId, request);
        return new ExecutionResult("WORK_TASK", created.id(), created.createdAt());
    }

    ValidatedAction validateFeeding(UUID farmId, FeedDtos.ScheduleRequest request) {
        if (request == null || request.feedTypeId() == null || request.plannedQuantity() == null
                || request.scheduledTime() == null || request.startDate() == null
                || request.endDate() == null || request.frequency() == null || request.durationMinutes()==null
                || request.durationMinutes()<1 || request.durationMinutes()>1440) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Feeding schedule has missing fields");
        }
        OperationsPolicy.valid(request.plannedQuantity().signum() > 0
                && request.plannedQuantity().precision() <= 12, "Invalid feeding quantity");
        OperationsPolicy.valid(request.startDate().atTime(request.scheduledTime()).isAfter(clock.now()),
                "Feeding schedule must start in the future");
        OperationsPolicy.valid(!request.endDate().isBefore(request.startDate()), "Invalid feeding date range");
        OperationsPolicy.valid(request.frequency() != Frequency.ONCE
                || request.startDate().equals(request.endDate()), "ONCE requires equal start/end date");
        policy.scope(farmId, request.barnId(), request.productionBatchId(), false);
        // A lot on its care calendar (Lịch lô) is fed by it: a second schedule here would feed it twice.
        UUID lot = request.productionBatchId() != null ? request.productionBatchId()
                : catalog.runningLot(farmId, request.barnId()).map(BatchResponse::id).orElse(null);
        if (lot != null && carePlans.plans(farmId).stream().anyMatch(p -> lot.equals(p.productionBatchId())))
            throw new FeedingInCarePlan();
        FeedType type = feedService.getType(farmId, request.feedTypeId());
        OperationsPolicy.available(type.status() == FeedStatus.ACTIVE, "Feed type inactive");
        policy.assignee(farmId, request.assignedMembershipId());
        times.assertAssignmentAvailable(new Plan(UUID.randomUUID(),farmId,
                new SourceRef(SourceType.FEEDING,UUID.randomUUID()),request.assignedMembershipId(),
                new Rule(request.startDate(),request.endDate(),request.scheduledTime(),request.durationMinutes(),request.frequency()==Frequency.DAILY),
                request.startDate(),0,null));
        UUID targetId = request.barnId() == null ? request.productionBatchId() : request.barnId();
        String targetKind = request.barnId() == null ? "PRODUCTION_BATCH" : "BARN";
        return new ValidatedAction(new BusinessActionCommand.FeedingSchedule(request),
                targetKind, targetId, request);
    }

    ExecutionResult executeFeeding(UUID farmId, UUID proposalId, FeedDtos.ScheduleRequest request) {
        FeedSchedule created = feedService.createSchedule(farmId, "agent-proposal:" + proposalId, request);
        return new ExecutionResult("FEEDING_SCHEDULE", created.id(), created.createdAt());
    }

    ValidatedAction validateVaccination(UUID farmId,
            VaccinationDtos.ScheduleRequest request) {
        if (request == null || request.targetScope() != TargetScope.CATTLE || request.barnId() != null
                || request.cattleIds() == null || request.cattleIds().isEmpty()
                || request.cattleIds().size() > 20 || request.cattleIds().contains(null)
                || new HashSet<>(request.cattleIds()).size() != request.cattleIds().size()
                || request.status() != null || request.scheduledDate() == null
                || request.vaccineName() == null || request.vaccineName().isBlank()
                || request.vaccineName().length() > 150
                || request.preventedDisease() == null || request.preventedDisease().isBlank()
                || request.preventedDisease().length() > 200
                || request.plannedDosage() == null || request.plannedDosage().isBlank()
                || request.plannedDosage().length() > 500 || request.scheduledTime()==null
                || request.durationMinutes()==null || request.durationMinutes()<1 || request.durationMinutes()>1440) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid explicit-cattle vaccination schedule");
        }
        OperationsPolicy.valid(request.scheduledDate().isAfter(clock.now().toLocalDate()),
                "Vaccination date must be in the future");
        policy.assignee(farmId, request.assignedMembershipId());
        vaccinationRepository.resolve(farmId, TargetScope.CATTLE, null, request.cattleIds());
        times.assertAssignmentAvailable(new Plan(UUID.randomUUID(),farmId,
                new SourceRef(SourceType.VACCINATION,UUID.randomUUID()),request.assignedMembershipId(),
                new Rule(request.scheduledDate(),request.scheduledDate(),request.scheduledTime(),request.durationMinutes(),false),
                request.scheduledDate(),0,null));
        return new ValidatedAction(new BusinessActionCommand.VaccinationSchedule(request),
                "FARM", farmId, request);
    }

    ExecutionResult executeVaccination(UUID farmId, UUID proposalId,
            VaccinationDtos.ScheduleRequest request) {
        VaccinationSchedule created = vaccinationService.createSchedule(farmId,
                "agent-proposal:" + proposalId, request);
        return new ExecutionResult("VACCINATION_SCHEDULE", created.id(), created.createdAt());
    }
}
