package com.smartcattle.core_service.domain.operations.care;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.smartcattle.core_service.domain.operations.work.WorkDurationDeserializer;
import com.smartcattle.core_service.domain.operations.work.WorkTimeVersionDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.ScheduleStatus;
import jakarta.validation.constraints.*;
import java.time.*;
import java.util.UUID;
public final class CareDtos {
    private CareDtos() {}
    public enum Priority {LOW,NORMAL,HIGH,URGENT}
    public record ScheduleRequest(UUID barnId,UUID cattleId,@NotBlank @Size(max=2000) String taskContent,
            @NotNull LocalDateTime scheduledAt,@NotNull Priority priority,UUID assignedMembershipId,
            @JsonDeserialize(using=WorkDurationDeserializer.class) @JsonInclude(JsonInclude.Include.NON_NULL) @NotNull @Min(1) @Max(1440) Integer durationMinutes) {
        public ScheduleRequest(UUID barnId,UUID cattleId,String taskContent,LocalDateTime scheduledAt,Priority priority,UUID assignedMembershipId) {
            this(barnId,cattleId,taskContent,scheduledAt,priority,assignedMembershipId,null);
        }
    }
    public record SchedulePatch(UUID barnId,UUID cattleId,@Size(min=1,max=2000) String taskContent,
            LocalDateTime scheduledAt,Priority priority,UUID assignedMembershipId,ScheduleStatus status,
            @JsonDeserialize(using=WorkDurationDeserializer.class) @JsonInclude(JsonInclude.Include.NON_NULL) @Min(1) @Max(1440) Integer durationMinutes,
            @JsonDeserialize(using=WorkTimeVersionDeserializer.class) @JsonInclude(JsonInclude.Include.NON_NULL) @PositiveOrZero Long expectedTimePlanVersion) {
        public SchedulePatch(UUID barnId,UUID cattleId,String taskContent,LocalDateTime scheduledAt,Priority priority,UUID assignedMembershipId,ScheduleStatus status) {
            this(barnId,cattleId,taskContent,scheduledAt,priority,assignedMembershipId,status,null,null);
        }
    }
    @JsonIgnoreProperties(ignoreUnknown=true)
    public record CareSchedule(UUID id,UUID farmId,UUID barnId,UUID cattleId,String taskContent,LocalDateTime scheduledAt,
            Priority priority,UUID assignedMembershipId,ScheduleStatus status,UUID createdBy,Instant createdAt,Instant updatedAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer durationMinutes,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long timePlanVersion) {
        public CareSchedule(UUID id,UUID farmId,UUID barnId,UUID cattleId,String taskContent,LocalDateTime scheduledAt,
                Priority priority,UUID assignedMembershipId,ScheduleStatus status,UUID createdBy,Instant createdAt,Instant updatedAt) {
            this(id,farmId,barnId,cattleId,taskContent,scheduledAt,priority,assignedMembershipId,status,createdBy,createdAt,updatedAt,null,null);
        }
    }
    public record RecordRequest(UUID barnId,UUID cattleId,UUID scheduleId,@NotNull LocalDateTime performedAt,
            @NotBlank @Size(max=2000) String content,@NotBlank @Size(max=2000) String result,@Size(max=2000) String note) {}
    @JsonIgnoreProperties(ignoreUnknown=true)
    public record CareRecord(UUID id,UUID farmId,UUID barnId,UUID cattleId,UUID scheduleId,LocalDateTime performedAt,
            String content,String result,String note,UUID createdBy,Instant createdAt,String recordStatus,long recordVersion,Instant updatedAt) {
        public CareRecord {
            if(recordStatus==null)recordStatus="ACTIVE";
            if(updatedAt==null)updatedAt=createdAt;
        }
        public CareRecord(UUID id,UUID farmId,UUID barnId,UUID cattleId,UUID scheduleId,LocalDateTime performedAt,
                String content,String result,String note,UUID createdBy,Instant createdAt) {
            this(id,farmId,barnId,cattleId,scheduleId,performedAt,content,result,note,createdBy,createdAt,"ACTIVE",0,createdAt);
        }
    }
}
