package com.smartcattle.core_service.domain.operations.stock;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public final class StockDtos {
    private StockDtos() {}

    public enum StockItemKind {
        FEED,
        MEDICATION
    }

    public enum MovementType {
        OPENING,
        RECEIPT,
        ISSUE_FEED,
        ISSUE_TREATMENT,
        ADJUSTMENT,
        WASTAGE,
        PHYSICAL_RETURN
    }

    public record ActivateStockRequest(
            @NotNull StockItemKind itemKind,
            @NotNull UUID itemId,
            @NotNull @DecimalMin("0") @Digits(integer = 8, fraction = 6) BigDecimal openingBalance,
            @DecimalMin("0") @Digits(integer = 8, fraction = 6) BigDecimal lowStockThreshold,
            @Size(max = 1000) String reason) {}

    public record ThresholdPatchRequest(
            @NotNull Long expectedVersion,
            @DecimalMin("0") @Digits(integer = 8, fraction = 6) BigDecimal lowStockThreshold) {}

    public record StockQuantityRequest(
            @NotNull Long expectedVersion,
            @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 8, fraction = 6) BigDecimal quantity,
            @Size(max = 1000) String reason,
            @Size(max = 40) String sourceType,
            UUID sourceId) {
        public StockQuantityRequest(Long expectedVersion, BigDecimal quantity, String reason) {
            this(expectedVersion, quantity, reason, null, null);
        }
    }

    public record StockAdjustmentRequest(
            @NotNull Long expectedVersion,
            @NotNull @Digits(integer = 8, fraction = 6) BigDecimal quantityDelta,
            @NotBlank @Size(max = 1000) String reason) {}

    public record StockItem(
            UUID id,
            UUID farmId,
            StockItemKind itemKind,
            UUID itemId,
            String itemName,
            String catalogStatus,
            String unit,
            BigDecimal onHandQuantity,
            BigDecimal lowStockThreshold,
            boolean lowStock,
            boolean lowStockAlertActive,
            long lowStockAlertEpoch,
            long version,
            Instant activatedAt,
            UUID activatedBy,
            Instant updatedAt) {}

    public record StockLedgerEntry(
            UUID id,
            UUID farmId,
            UUID stockItemId,
            StockItemKind itemKind,
            UUID itemId,
            MovementType movementType,
            BigDecimal quantityDelta,
            BigDecimal balanceAfter,
            String unit,
            String reason,
            String sourceType,
            UUID sourceId,
            UUID actorId,
            Instant createdAt) {}
}
