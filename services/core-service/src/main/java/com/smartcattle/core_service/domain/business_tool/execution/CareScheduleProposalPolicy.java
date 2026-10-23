package com.smartcattle.core_service.domain.business_tool.execution;

import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.CreateRequest;
import com.smartcattle.core_service.domain.operations.care.CareDtos.ScheduleRequest;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.shared.OperationsPolicy;
import com.smartcattle.core_service.domain.operations.work.WorkTimeService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Plan;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Rule;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SourceRef;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class CareScheduleProposalPolicy {
    private final OperationsPolicy operations;
    private final OperationsClock clock;
    private final WorkTimeService times;

    public void validate(UUID farmId, CreateRequest request) {
        if (request == null || (request.barnId() == null) == (request.cattleId() == null)
                || request.taskContent() == null || request.taskContent().isBlank()
                || request.taskContent().trim().length() > 2000 || request.taskContent().indexOf('\0') >= 0
                || request.scheduledAt() == null || !request.scheduledAt().isAfter(clock.now())
                || request.priority() == null) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid care schedule proposal");
        }
        if (request.durationMinutes() == null || request.durationMinutes() < 1 || request.durationMinutes() > 1440) {
            throw new AppException(ErrorCode.INVALID_INPUT, "durationMinutes (1..1440) is required; recreate legacy proposals with an explicit time window");
        }
        ScheduleRequest schedule = new ScheduleRequest(request.barnId(), request.cattleId(),
                request.taskContent().trim(), request.scheduledAt(), request.priority(),
                request.assignedMembershipId(), request.durationMinutes());
        operations.scope(farmId, schedule.barnId(), schedule.cattleId(), true);
        operations.assignee(farmId, schedule.assignedMembershipId());
        var date = schedule.scheduledAt().toLocalDate();
        times.assertAssignmentAvailable(new Plan(UUID.randomUUID(), farmId,
                new SourceRef(SourceType.CARE, UUID.randomUUID()), schedule.assignedMembershipId(),
                new Rule(date, date, schedule.scheduledAt().toLocalTime(), schedule.durationMinutes(), false), date, 0, null));
    }
}
