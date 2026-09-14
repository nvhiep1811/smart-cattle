package com.smartcattle.core_service.domain.operations.feed;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;

public final class FeedDtos {
    private FeedDtos() {}
    public enum FeedStatus {ACTIVE,INACTIVE}
    public enum Frequency {ONCE,DAILY}
    public enum ScheduleStatus {PLANNED,IN_PROGRESS,COMPLETED,CANCELLED}
    public record TypeRequest(@NotBlank @Size(max=150) String name,@NotBlank @Size(max=40) String unit,
            @Positive BigDecimal kgPerUnit,@NotNull @PositiveOrZero BigDecimal referencePrice,FeedStatus status) {}
    public record TypePatch(@Size(min=1,max=150) String name,@Size(min=1,max=40) String unit,
            @Positive BigDecimal kgPerUnit,@PositiveOrZero BigDecimal referencePrice,FeedStatus status) {}
    @JsonIgnoreProperties(ignoreUnknown=true)
    public record FeedType(UUID id,UUID farmId,String name,String unit,BigDecimal kgPerUnit,BigDecimal referencePrice,FeedStatus status,Instant createdAt,Instant updatedAt) {}
    public record ScheduleRequest(UUID barnId,UUID productionBatchId,@NotNull UUID feedTypeId,@NotNull @Positive BigDecimal plannedQuantity,
            @NotNull LocalTime scheduledTime,@NotNull LocalDate startDate,LocalDate endDate,@NotNull Frequency frequency,UUID assignedMembershipId) {}
    public record SchedulePatch(UUID barnId,UUID productionBatchId,UUID feedTypeId,@Positive BigDecimal plannedQuantity,
            LocalTime scheduledTime,LocalDate startDate,LocalDate endDate,Frequency frequency,UUID assignedMembershipId,ScheduleStatus status) {}
    @JsonIgnoreProperties(ignoreUnknown=true)
    public record FeedSchedule(UUID id,UUID farmId,UUID barnId,UUID productionBatchId,UUID feedTypeId,BigDecimal plannedQuantity,
            LocalTime scheduledTime,LocalDate startDate,LocalDate endDate,Frequency frequency,UUID assignedMembershipId,ScheduleStatus status,
            UUID createdBy,Instant createdAt,Instant updatedAt) {}
    public record LogRequest(UUID barnId,UUID productionBatchId,@NotNull UUID feedTypeId,UUID scheduleId,LocalDateTime occurrenceAt,
            @NotNull @Positive BigDecimal actualQuantity,@NotNull LocalDateTime fedAt,@Size(max=2000) String note) {}
    public record VoidRequest(@NotBlank @Size(max=1000) String reason) {}
    @JsonIgnoreProperties(ignoreUnknown=true)
    public record FeedLog(UUID id,UUID farmId,UUID barnId,UUID productionBatchId,UUID feedTypeId,UUID scheduleId,LocalDateTime occurrenceAt,
            LocalDateTime fedAt,BigDecimal quantity,String unit,BigDecimal unitPrice,BigDecimal quantityKg,BigDecimal costAmount,String note,
            String status,String voidReason,UUID voidedBy,Instant voidedAt,UUID createdBy,Instant createdAt) {}
}
