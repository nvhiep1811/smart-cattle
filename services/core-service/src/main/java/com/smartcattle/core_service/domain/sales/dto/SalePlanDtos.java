package com.smartcattle.core_service.domain.sales.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class SalePlanDtos {
    private SalePlanDtos() {}
    public enum PreparationStatus { PLANNED, READY }

    public record ItemRequest(@NotNull UUID cattleId,
            @Positive @Digits(integer=9,fraction=3) BigDecimal expectedWeightKg,
            @PositiveOrZero @Digits(integer=15,fraction=2) BigDecimal expectedPricePerKg,
            @NotNull PreparationStatus preparationStatus, @Size(max=2000) String note) {
        @JsonAnySetter public void rejectUnknown(String field,Object value) {unknown(field);}
    }
    public record CreateRequest(@NotBlank @Size(max=150) String name, @NotNull LocalDate expectedSaleDate,
            @Size(max=2000) String selectionCriteria, @Size(max=2000) String note,
            @NotNull @Size(max=200) List<@NotNull @Valid ItemRequest> items) {
        @JsonAnySetter public void rejectUnknown(String field,Object value) {unknown(field);}
    }
    public record UpdateRequest(@NotNull @PositiveOrZero Long expectedVersion,
            @NotBlank @Size(max=150) String name, @NotNull LocalDate expectedSaleDate,
            @Size(max=2000) String selectionCriteria, @Size(max=2000) String note) {
        @JsonAnySetter public void rejectUnknown(String field,Object value) {unknown(field);}
    }
    public record ReplaceItemsRequest(@NotNull @PositiveOrZero Long expectedVersion,
            @NotNull @Size(max=200) List<@NotNull @Valid ItemRequest> items) {
        @JsonAnySetter public void rejectUnknown(String field,Object value) {unknown(field);}
    }
    public record CancelRequest(@NotNull @PositiveOrZero Long expectedVersion,
            @NotBlank @Size(max=1000) String reason) {
        @JsonAnySetter public void rejectUnknown(String field,Object value) {unknown(field);}
    }
    private static void unknown(String field) {throw new IllegalArgumentException("Unknown sale plan field: "+field);}

    public record Header(UUID id, UUID farmId, String name, LocalDate expectedSaleDate,
            String selectionCriteria, String note, String status, long version, UUID createdBy,
            Instant createdAt, Instant updatedAt, String cancelReason, UUID cancelledBy, Instant cancelledAt) {}
    public record Item(UUID id, UUID cattleId, String cattleCode, BigDecimal expectedWeightKg,
            BigDecimal expectedPricePerKg, BigDecimal expectedAmount, String preparationStatus,
            String note, String cattleStatus, boolean eligible) {}
    public record Reason(String code, UUID cattleId) {}
    public record Estimate(String currency, int cattleCount, BigDecimal totalExpectedWeightKg,
            BigDecimal totalExpectedRevenue, List<Reason> reasons) {}
    public record Plan(UUID id, UUID farmId, String name, LocalDate expectedSaleDate,
            String selectionCriteria, String note, String status, long version, UUID createdBy,
            Instant createdAt, Instant updatedAt, String cancelReason, UUID cancelledBy, Instant cancelledAt,
            List<Item> items, Estimate estimate) {}
}
