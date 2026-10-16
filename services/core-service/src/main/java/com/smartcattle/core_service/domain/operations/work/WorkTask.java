package com.smartcattle.core_service.domain.operations.work;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.TimingState;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown=true)
public record WorkTask(UUID id,UUID farmId,UUID feedingScheduleId,UUID careScheduleId,UUID vaccinationScheduleId,LocalDateTime scheduledAt,
        UUID assignedMembershipId,String status,UUID createdBy,Instant createdAt,Instant updatedAt,
        SourceType sourceType,String title,String description,LocalDateTime dueAt,Priority priority,
        int progressPercent,String progressNote,String result,String cancellationReason,
        LocalDateTime startedAt,LocalDateTime completedAt,long version,
        @JsonInclude(JsonInclude.Include.NON_NULL) UUID timeSlotId,
        @JsonInclude(JsonInclude.Include.NON_NULL) TimingState timingState,
        @JsonInclude(JsonInclude.Include.NON_NULL) LocalDateTime plannedStartsAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) LocalDateTime plannedEndsAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) Long timePlanVersion,
        @JsonInclude(JsonInclude.Include.NON_NULL) UUID executionRoundId,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean deadlineOverdue,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean executionOverrun,
        @JsonInclude(JsonInclude.Include.NON_NULL) LocalDateTime evaluatedAt) {
    public WorkTask(UUID id,UUID farmId,UUID feedingScheduleId,UUID careScheduleId,UUID vaccinationScheduleId,LocalDateTime scheduledAt,
                    UUID member,String status,UUID actor,Instant createdAt,Instant updatedAt,SourceType sourceType,String title,String description,
                    LocalDateTime dueAt,Priority priority,int progressPercent,String progressNote,String result,String cancellationReason,
                    LocalDateTime startedAt,LocalDateTime completedAt,long version) {
        this(id,farmId,feedingScheduleId,careScheduleId,vaccinationScheduleId,scheduledAt,member,status,actor,createdAt,updatedAt,
                sourceType,title,description,dueAt,priority,progressPercent,progressNote,result,cancellationReason,startedAt,completedAt,
                version,null,null,null,null,null,null,null,null,null);
    }
}
