package com.smartcattle.core_service.domain.operations.expense;

import jakarta.validation.constraints.*;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;

public final class ExpenseDtos {
    private ExpenseDtos() {}
    public record CreateRequest(UUID barnId, UUID cattleId, UUID productionBatchId,
            @NotBlank @Size(max=80) String category, @NotNull @PositiveOrZero BigDecimal amount,
            @NotNull LocalDate incurredDate, @NotBlank @Size(max=2000) String description,
            UUID feedTypeId, UUID medicationId, UUID workTaskId) {
        @JsonAnySetter public void rejectUnknown(String field,Object value) {throw new IllegalArgumentException("Unknown expense field: "+field);}
    }
    public record PatchRequest(@Size(min=1,max=80) String category,@PositiveOrZero BigDecimal amount,
            LocalDate incurredDate,@Size(min=1,max=2000) String description,@NotBlank @Size(max=1000) String reason) {
        @JsonAnySetter public void rejectUnknown(String field,Object value) {throw new IllegalArgumentException("Unknown expense field: "+field);}
    }
    public record VoidRequest(@NotBlank @Size(max=1000) String reason) {
        @JsonAnySetter public void rejectUnknown(String field,Object value) {throw new IllegalArgumentException("Unknown expense field: "+field);}
    }
    public record Total(LocalDate from,LocalDate to,BigDecimal amount) {}
    public record Expense(UUID id, UUID farmId, UUID barnId, UUID cattleId, UUID productionBatchId,
            String category, BigDecimal amount, LocalDate incurredDate, String description,
            UUID feedTypeId, UUID medicationId, UUID workTaskId, UUID createdBy,
            String sourceType, UUID sourceId, String status, Instant createdAt, Instant updatedAt,
            String voidReason, UUID voidedBy, Instant voidedAt) {}
}
