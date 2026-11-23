package com.smartcattle.core_service.domain.sync.journal;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedStatus;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.Frequency;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.ScheduleStatus;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.TargetScope;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.TargetStatus;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.TimingState;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.UUID;

/** Explicit offline allowlists for operational data; financial fields are intentionally absent. */
public final class SyncOperationProjections {
    private SyncOperationProjections() { }

    public record FeedType(UUID id, UUID farmId, String name, String unit, BigDecimal kgPerUnit,
            FeedStatus status, Instant createdAt, Instant updatedAt) { }

    public record FeedingSchedule(UUID id, UUID farmId, UUID barnId, UUID productionBatchId,
            UUID feedTypeId, BigDecimal plannedQuantity, LocalTime scheduledTime, LocalDate startDate,
            LocalDate endDate, Frequency frequency, UUID assignedMembershipId, ScheduleStatus status,
            UUID createdBy, Instant createdAt, Instant updatedAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer durationMinutes,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long timePlanVersion,
            @JsonInclude(JsonInclude.Include.NON_NULL) UUID executionRoundId) { }

    public record DailyFeedLog(UUID id, UUID farmId, UUID barnId, UUID productionBatchId,
            UUID feedTypeId, UUID scheduleId, LocalDateTime occurrenceAt, LocalDateTime fedAt,
            BigDecimal quantity, String unit, BigDecimal quantityKg, String note, String status,
            String voidReason, UUID voidedBy, Instant voidedAt, UUID createdBy, Instant createdAt) { }

    public record CareSchedule(UUID id, UUID farmId, UUID barnId, UUID cattleId, String taskContent,
            LocalDateTime scheduledAt, Priority priority,
            UUID assignedMembershipId, ScheduleStatus status, UUID createdBy, Instant createdAt,
            Instant updatedAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer durationMinutes,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long timePlanVersion) { }

    public record CareRecord(UUID id, UUID farmId, UUID barnId, UUID cattleId, UUID scheduleId,
            LocalDateTime performedAt, String content, String result, String note, UUID createdBy,
            Instant createdAt, String recordStatus, long recordVersion, Instant updatedAt) { }

    public record VaccinationSchedule(UUID id, UUID farmId, TargetScope targetScope, UUID barnId,
            String vaccineName, String preventedDisease, String plannedDosage, LocalDate scheduledDate,
            UUID assignedMembershipId, com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.ScheduleStatus status,
            UUID createdBy, Instant createdAt, Instant updatedAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) LocalTime scheduledTime,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer durationMinutes,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long timePlanVersion) { }

    public record VaccinationTarget(UUID id, UUID farmId, UUID scheduleId, UUID cattleId, boolean selected,
            TargetStatus status, String reason, Instant createdAt, Instant updatedAt) { }

    public record VaccinationRecord(UUID id, UUID farmId, UUID cattleId, UUID scheduleId, UUID targetId,
            String vaccineName, String dosage, LocalDateTime vaccinatedAt, String vaccineLot,
            String reaction, String note, UUID createdBy, Instant createdAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) UUID executionSessionId,
            String recordStatus,long recordVersion,Instant updatedAt) {
        public VaccinationRecord(UUID id, UUID farmId, UUID cattleId, UUID scheduleId, UUID targetId,
                String vaccineName, String dosage, LocalDateTime vaccinatedAt, String vaccineLot,
                String reaction, String note, UUID createdBy, Instant createdAt,UUID executionSessionId) {
            this(id,farmId,cattleId,scheduleId,targetId,vaccineName,dosage,vaccinatedAt,vaccineLot,reaction,note,createdBy,createdAt,executionSessionId,"ACTIVE",0,createdAt);
        }
        public VaccinationRecord(UUID id, UUID farmId, UUID cattleId, UUID scheduleId, UUID targetId,
                String vaccineName, String dosage, LocalDateTime vaccinatedAt, String vaccineLot,
                String reaction, String note, UUID createdBy, Instant createdAt) {
            this(id, farmId, cattleId, scheduleId, targetId, vaccineName, dosage, vaccinatedAt,
                    vaccineLot, reaction, note, createdBy, createdAt, null);
        }
    }

    public record OfflineWorkTask(UUID id, UUID farmId, UUID feedingScheduleId, UUID careScheduleId,
            UUID vaccinationScheduleId, LocalDateTime scheduledAt, UUID assignedMembershipId,
            String status, UUID createdBy, Instant createdAt, Instant updatedAt,
            SourceType sourceType, String title, String description, LocalDateTime dueAt, Priority priority,
            int progressPercent, String progressNote, String result, String cancellationReason,
            LocalDateTime startedAt, LocalDateTime completedAt, long version,
            @JsonInclude(JsonInclude.Include.NON_NULL) UUID timeSlotId,
            @JsonInclude(JsonInclude.Include.NON_NULL) TimingState timingState,
            @JsonInclude(JsonInclude.Include.NON_NULL) LocalDateTime plannedStartsAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) LocalDateTime plannedEndsAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long timePlanVersion,
            @JsonInclude(JsonInclude.Include.NON_NULL) UUID executionRoundId) { }
}
