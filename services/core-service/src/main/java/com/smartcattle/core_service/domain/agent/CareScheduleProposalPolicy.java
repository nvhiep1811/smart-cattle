package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.AgentActionProposalDtos.CreateRequest;
import com.smartcattle.core_service.domain.operations.care.CareDtos.ScheduleRequest;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.shared.OperationsPolicy;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class CareScheduleProposalPolicy {
    private final OperationsPolicy operations;
    private final OperationsClock clock;

    public void validate(UUID farmId, CreateRequest request) {
        if (request == null || (request.barnId() == null) == (request.cattleId() == null)
                || request.taskContent() == null || request.taskContent().isBlank()
                || request.taskContent().trim().length() > 2000 || request.taskContent().indexOf('\0') >= 0
                || request.scheduledAt() == null || !request.scheduledAt().isAfter(clock.now())
                || request.priority() == null) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid care schedule proposal");
        }
        ScheduleRequest schedule = new ScheduleRequest(request.barnId(), request.cattleId(),
                request.taskContent().trim(), request.scheduledAt(), request.priority(),
                request.assignedMembershipId());
        operations.scope(farmId, schedule.barnId(), schedule.cattleId(), true);
        operations.assignee(farmId, schedule.assignedMembershipId());
    }
}
