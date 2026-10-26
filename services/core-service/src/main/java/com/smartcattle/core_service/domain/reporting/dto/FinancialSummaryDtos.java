package com.smartcattle.core_service.domain.reporting.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

public final class FinancialSummaryDtos {
    private FinancialSummaryDtos() {}
    public record ExpenseBreakdown(BigDecimal cattle,BigDecimal productionBatch,BigDecimal barn,BigDecimal farmGeneral) {}
    public record Summary(UUID farmId,LocalDate from,LocalDate to,String currency,
            long transactionCount,long cattleSoldCount,BigDecimal totalSoldWeightKg,
            BigDecimal revenue,BigDecimal expenses,BigDecimal periodDifference,
            ExpenseBreakdown expenseBreakdown,String interpretation,String allocationPolicy) {}
}
