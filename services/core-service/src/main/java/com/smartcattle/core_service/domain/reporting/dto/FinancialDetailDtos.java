package com.smartcattle.core_service.domain.reporting.dto;

import com.smartcattle.core_service.common.paging.PageResponse;
import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;

public final class FinancialDetailDtos {
    private FinancialDetailDtos() {}
    public record ExpenseRow(UUID id, LocalDate incurredDate, String category, BigDecimal amount,
            String description, UUID cattleId, UUID barnId, UUID productionBatchId,
            String sourceType, UUID sourceId) {}
    public record SaleRow(UUID id, LocalDateTime soldAt, String buyerInfo, String documentCode,
            int cattleCount, BigDecimal totalWeightKg, BigDecimal totalAmount) {}
    public record Expenses(UUID farmId, LocalDate from, LocalDate to, String currency,
            BigDecimal totalAmount, PageResponse<ExpenseRow> rows) {}
    public record Sales(UUID farmId, LocalDate from, LocalDate to, String currency,
            BigDecimal totalAmount, long cattleSoldCount, BigDecimal totalSoldWeightKg,
            PageResponse<SaleRow> rows) {}
}
