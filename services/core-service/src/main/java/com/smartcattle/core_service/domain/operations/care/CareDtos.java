package com.smartcattle.core_service.domain.operations.care;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.ScheduleStatus;
import jakarta.validation.constraints.*;
import java.time.*;
import java.util.UUID;
public final class CareDtos {
    private CareDtos() {}
    public enum Priority {LOW,NORMAL,HIGH,URGENT}
    public record ScheduleRequest(UUID barnId,UUID cattleId,@NotBlank @Size(max=2000) String taskContent,
            @NotNull LocalDateTime scheduledAt,@NotNull Priority priority,UUID assignedMembershipId) {}
    public record SchedulePatch(UUID barnId,UUID cattleId,@Size(min=1,max=2000) String taskContent,
            LocalDateTime scheduledAt,Priority priority,UUID assignedMembershipId,ScheduleStatus status) {}
    @JsonIgnoreProperties(ignoreUnknown=true)
    public record CareSchedule(UUID id,UUID farmId,UUID barnId,UUID cattleId,String taskContent,LocalDateTime scheduledAt,
            Priority priority,UUID assignedMembershipId,ScheduleStatus status,UUID createdBy,Instant createdAt,Instant updatedAt) {}
    public record RecordRequest(UUID barnId,UUID cattleId,UUID scheduleId,@NotNull LocalDateTime performedAt,
            @NotBlank @Size(max=2000) String content,@NotBlank @Size(max=2000) String result,@Size(max=2000) String note) {}
    @JsonIgnoreProperties(ignoreUnknown=true)
    public record CareRecord(UUID id,UUID farmId,UUID barnId,UUID cattleId,UUID scheduleId,LocalDateTime performedAt,
            String content,String result,String note,UUID createdBy,Instant createdAt) {}
}
