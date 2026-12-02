package com.smartcattle.core_service.domain.operations.feed;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.smartcattle.core_service.domain.operations.work.WorkDurationDeserializer;
import com.smartcattle.core_service.domain.operations.work.WorkTimeVersionDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;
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
            @Positive BigDecimal kgPerUnit,@PositiveOrZero BigDecimal referencePrice,FeedStatus status,
            Boolean confirmPriceJump) {
        public TypePatch(String name,String unit,BigDecimal kgPerUnit,BigDecimal referencePrice,FeedStatus status) {
            this(name,unit,kgPerUnit,referencePrice,status,null);
        }
    }
    public record RepriceLogsRequest(
            @NotNull LocalDateTime from,
            @NotNull LocalDateTime to,
            @NotNull @PositiveOrZero @Digits(integer=14,fraction=2) BigDecimal unitPrice,
            @NotBlank @Size(min=5,max=1000) String reason,
            UUID productionBatchId,
            /** Also make the new price the feed type's reference price (default true), so the next feeding uses it. */
            Boolean updateReferencePrice) {}
    public record RepriceLogsResponse(int replacedCount,BigDecimal oldTotalCost,BigDecimal newTotalCost) {}
    @JsonIgnoreProperties(ignoreUnknown=true)
    public record FeedType(UUID id,UUID farmId,String name,String unit,BigDecimal kgPerUnit,BigDecimal referencePrice,FeedStatus status,Instant createdAt,Instant updatedAt) {}
    public record FeedTypeOption(UUID id, String name, String unit) {}
    public record ScheduleRequest(UUID barnId,UUID productionBatchId,@NotNull UUID feedTypeId,@NotNull @Positive BigDecimal plannedQuantity,
            @NotNull LocalTime scheduledTime,@NotNull LocalDate startDate,LocalDate endDate,@NotNull Frequency frequency,UUID assignedMembershipId,
            @JsonDeserialize(using=WorkDurationDeserializer.class) @JsonInclude(JsonInclude.Include.NON_NULL) @NotNull @Min(1) @Max(1440) Integer durationMinutes) {
        public ScheduleRequest(UUID barnId,UUID productionBatchId,UUID feedTypeId,BigDecimal plannedQuantity,LocalTime scheduledTime,
                LocalDate startDate,LocalDate endDate,Frequency frequency,UUID assignedMembershipId) {
            this(barnId,productionBatchId,feedTypeId,plannedQuantity,scheduledTime,startDate,endDate,frequency,assignedMembershipId,null);
        }
    }
    public record SchedulePatch(UUID barnId,UUID productionBatchId,UUID feedTypeId,@Positive BigDecimal plannedQuantity,
            LocalTime scheduledTime,LocalDate startDate,LocalDate endDate,Frequency frequency,UUID assignedMembershipId,ScheduleStatus status,
            @JsonDeserialize(using=WorkDurationDeserializer.class) @JsonInclude(JsonInclude.Include.NON_NULL) @Min(1) @Max(1440) Integer durationMinutes,
            @JsonDeserialize(using=WorkTimeVersionDeserializer.class) @JsonInclude(JsonInclude.Include.NON_NULL) @PositiveOrZero Long expectedTimePlanVersion) {
        public SchedulePatch(UUID barnId,UUID productionBatchId,UUID feedTypeId,BigDecimal plannedQuantity,LocalTime scheduledTime,
                LocalDate startDate,LocalDate endDate,Frequency frequency,UUID assignedMembershipId,ScheduleStatus status) {
            this(barnId,productionBatchId,feedTypeId,plannedQuantity,scheduledTime,startDate,endDate,frequency,assignedMembershipId,status,null,null);
        }
    }
    @JsonIgnoreProperties(ignoreUnknown=true)
    public record FeedSchedule(UUID id,UUID farmId,UUID barnId,UUID productionBatchId,UUID feedTypeId,BigDecimal plannedQuantity,
            LocalTime scheduledTime,LocalDate startDate,LocalDate endDate,Frequency frequency,UUID assignedMembershipId,ScheduleStatus status,
            UUID createdBy,Instant createdAt,Instant updatedAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer durationMinutes,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long timePlanVersion,
            @JsonInclude(JsonInclude.Include.NON_NULL) UUID executionRoundId) {
        public FeedSchedule(UUID id,UUID farmId,UUID barnId,UUID productionBatchId,UUID feedTypeId,BigDecimal plannedQuantity,
                LocalTime scheduledTime,LocalDate startDate,LocalDate endDate,Frequency frequency,UUID assignedMembershipId,ScheduleStatus status,
                UUID createdBy,Instant createdAt,Instant updatedAt) {
            this(id,farmId,barnId,productionBatchId,feedTypeId,plannedQuantity,scheduledTime,startDate,endDate,frequency,assignedMembershipId,status,createdBy,createdAt,updatedAt,null,null,null);
        }
    }
    public record LogRequest(UUID barnId,UUID productionBatchId,@NotNull UUID feedTypeId,UUID scheduleId,LocalDateTime occurrenceAt,
            @NotNull @Positive BigDecimal actualQuantity,@NotNull LocalDateTime fedAt,@Size(max=2000) String note) {}
    public record VoidRequest(@NotBlank @Size(max=1000) String reason) {}
    public record ReplaceRequest(@NotNull @Positive BigDecimal actualQuantity, @NotNull LocalDateTime fedAt,
                                 @NotBlank @Size(max=1000) String reason) {}
    @JsonIgnoreProperties(ignoreUnknown=true)
    public record FeedLog(UUID id,UUID farmId,UUID barnId,UUID productionBatchId,UUID feedTypeId,UUID scheduleId,LocalDateTime occurrenceAt,
            LocalDateTime fedAt,BigDecimal quantity,String unit,BigDecimal unitPrice,BigDecimal quantityKg,BigDecimal costAmount,String note,
            String status,String voidReason,UUID voidedBy,Instant voidedAt,UUID createdBy,Instant createdAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) UUID predecessorId,
            @JsonInclude(JsonInclude.Include.NON_NULL) String replacementReason) {
        public FeedLog(UUID id,UUID farmId,UUID barnId,UUID productionBatchId,UUID feedTypeId,UUID scheduleId,LocalDateTime occurrenceAt,
                LocalDateTime fedAt,BigDecimal quantity,String unit,BigDecimal unitPrice,BigDecimal quantityKg,BigDecimal costAmount,String note,
                String status,String voidReason,UUID voidedBy,Instant voidedAt,UUID createdBy,Instant createdAt) {
            this(id,farmId,barnId,productionBatchId,feedTypeId,scheduleId,occurrenceAt,fedAt,quantity,unit,unitPrice,
                    quantityKg,costAmount,note,status,voidReason,voidedBy,voidedAt,createdBy,createdAt,null,null);
        }
    }
}
