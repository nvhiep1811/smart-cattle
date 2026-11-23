package com.smartcattle.core_service.domain.operations.vaccination;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.smartcattle.core_service.domain.operations.work.WorkDurationDeserializer;
import com.smartcattle.core_service.domain.operations.work.WorkTimeVersionDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.*;
import java.time.*;
import java.util.List;
import java.util.UUID;

public final class VaccinationDtos {
    private VaccinationDtos() {}
    public enum TargetScope {FARM,BARN,CATTLE}
    public enum ScheduleStatus {PLANNED,IN_PROGRESS,COMPLETED,CANCELLED}
    public enum TargetStatus {PENDING,POSTPONED,SKIPPED,COMPLETED}
    public record ScheduleRequest(@NotNull TargetScope targetScope,UUID barnId,@Size(max=500) List<@NotNull UUID> cattleIds,
            @NotBlank @Size(max=150) String vaccineName,@NotBlank @Size(max=200) String preventedDisease,
            @NotBlank @Size(max=500) String plannedDosage,@NotNull LocalDate scheduledDate,UUID assignedMembershipId,ScheduleStatus status,
            @JsonInclude(JsonInclude.Include.NON_NULL) @NotNull LocalTime scheduledTime,
            @JsonDeserialize(using=WorkDurationDeserializer.class) @JsonInclude(JsonInclude.Include.NON_NULL) @NotNull @Min(1) @Max(1440) Integer durationMinutes) {
        public ScheduleRequest(TargetScope targetScope,UUID barnId,List<UUID> cattleIds,String vaccineName,String preventedDisease,
                String plannedDosage,LocalDate scheduledDate,UUID assignedMembershipId,ScheduleStatus status) {
            this(targetScope,barnId,cattleIds,vaccineName,preventedDisease,plannedDosage,scheduledDate,assignedMembershipId,status,null,null);
        }
    }
    public record SchedulePatch(TargetScope targetScope,UUID barnId,@Size(max=500) List<@NotNull UUID> cattleIds,
            @Size(min=1,max=150) String vaccineName,@Size(min=1,max=200) String preventedDisease,
            @Size(min=1,max=500) String plannedDosage,LocalDate scheduledDate,UUID assignedMembershipId,ScheduleStatus status,
            Boolean refreshTargets,@Size(max=2000) String removalReason,
            @JsonInclude(JsonInclude.Include.NON_NULL) LocalTime scheduledTime,
            @JsonDeserialize(using=WorkDurationDeserializer.class) @JsonInclude(JsonInclude.Include.NON_NULL) @Min(1) @Max(1440) Integer durationMinutes,
            @JsonDeserialize(using=WorkTimeVersionDeserializer.class) @JsonInclude(JsonInclude.Include.NON_NULL) @PositiveOrZero Long expectedTimePlanVersion) {
        public SchedulePatch(TargetScope targetScope,UUID barnId,List<UUID> cattleIds,String vaccineName,String preventedDisease,
                String plannedDosage,LocalDate scheduledDate,UUID assignedMembershipId,ScheduleStatus status,Boolean refreshTargets,String removalReason) {
            this(targetScope,barnId,cattleIds,vaccineName,preventedDisease,plannedDosage,scheduledDate,assignedMembershipId,status,refreshTargets,removalReason,null,null,null);
        }
    }
    @JsonIgnoreProperties(ignoreUnknown=true)
    public record VaccinationSchedule(UUID id,UUID farmId,TargetScope targetScope,UUID barnId,String vaccineName,
            String preventedDisease,String plannedDosage,LocalDate scheduledDate,UUID assignedMembershipId,ScheduleStatus status,
            UUID createdBy,Instant createdAt,Instant updatedAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) LocalTime scheduledTime,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer durationMinutes,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long timePlanVersion) {
        public VaccinationSchedule(UUID id,UUID farmId,TargetScope targetScope,UUID barnId,String vaccineName,
                String preventedDisease,String plannedDosage,LocalDate scheduledDate,UUID assignedMembershipId,ScheduleStatus status,
                UUID createdBy,Instant createdAt,Instant updatedAt) {
            this(id,farmId,targetScope,barnId,vaccineName,preventedDisease,plannedDosage,scheduledDate,assignedMembershipId,status,createdBy,createdAt,updatedAt,null,null,null);
        }
    }
    public record TargetPatch(@NotNull TargetStatus status,@Size(max=2000) String reason) {}
    @JsonIgnoreProperties(ignoreUnknown=true)
    public record VaccinationTarget(UUID id,UUID farmId,UUID scheduleId,UUID cattleId,boolean selected,TargetStatus status,
            String reason,Instant createdAt,Instant updatedAt) {}
    public record RecordRequest(@NotNull UUID cattleId,UUID scheduleId,UUID targetId,
            @NotBlank @Size(max=150) String vaccineName,@NotBlank @Size(max=500) String dosage,@NotNull LocalDateTime vaccinatedAt,
            @Size(max=200) String vaccineLot,@Size(max=2000) String reaction,@Size(max=2000) String note,
            @JsonInclude(JsonInclude.Include.NON_NULL) UUID executionSessionId) {
        public RecordRequest(UUID cattleId,UUID scheduleId,UUID targetId,String vaccineName,String dosage,LocalDateTime vaccinatedAt,
                String vaccineLot,String reaction,String note) {
            this(cattleId,scheduleId,targetId,vaccineName,dosage,vaccinatedAt,vaccineLot,reaction,note,null);
        }
    }
    @JsonIgnoreProperties(ignoreUnknown=true)
    public record VaccinationRecord(UUID id,UUID farmId,UUID cattleId,UUID scheduleId,UUID targetId,String vaccineName,
            String dosage,LocalDateTime vaccinatedAt,String vaccineLot,String reaction,String note,UUID createdBy,Instant createdAt,UUID executionSessionId,
            String recordStatus,long recordVersion,Instant updatedAt) {
        public VaccinationRecord {
            if(recordStatus==null)recordStatus="ACTIVE";
            if(updatedAt==null)updatedAt=createdAt;
        }
        public VaccinationRecord(UUID id,UUID farmId,UUID cattleId,UUID scheduleId,UUID targetId,String vaccineName,String dosage,
                LocalDateTime vaccinatedAt,String vaccineLot,String reaction,String note,UUID createdBy,Instant createdAt,UUID executionSessionId) {
            this(id,farmId,cattleId,scheduleId,targetId,vaccineName,dosage,vaccinatedAt,vaccineLot,reaction,note,createdBy,createdAt,executionSessionId,"ACTIVE",0,createdAt);
        }
        public VaccinationRecord(UUID id,UUID farmId,UUID cattleId,UUID scheduleId,UUID targetId,String vaccineName,String dosage,
                LocalDateTime vaccinatedAt,String vaccineLot,String reaction,String note,UUID createdBy,Instant createdAt) {
            this(id,farmId,cattleId,scheduleId,targetId,vaccineName,dosage,vaccinatedAt,vaccineLot,reaction,note,createdBy,createdAt,null);
        }
    }
}
