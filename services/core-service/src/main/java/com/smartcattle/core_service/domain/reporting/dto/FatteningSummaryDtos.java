package com.smartcattle.core_service.domain.reporting.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public final class FatteningSummaryDtos {
    private FatteningSummaryDtos() { }

    public record HerdScope(
            long currentActiveHeadcount,
            long windowMemberCount,
            long soldInWindowCount,
            String denominatorRule) { }

    public record FcrSection(
            BigDecimal fcr,
            BigDecimal totalFeedKg,
            BigDecimal totalGainKg,
            List<String> reasons) { }

    public record FeedingSection(
            long activeLogCount,
            long convertedLogCount,
            long unconvertedLogCount,
            BigDecimal knownQuantityKg,
            BigDecimal recordedFeedCost) { }

    public record HealthSection(
            long observationCount,
            long severeObservationCount,
            long treatmentCount,
            BigDecimal recordedTreatmentCost,
            long unknownPriceTreatmentCount,
            boolean experimentalHealthIndexExcluded,
            String experimentalHealthPolicyVersion,
            String experimentalHealthLimitation) { }

    public record FinancialSection(
            String currency,
            LocalDate financialFromDate,
            LocalDate financialToDate,
            BigDecimal revenue,
            BigDecimal directExpenses,
            BigDecimal attributedCattleExpenses,
            BigDecimal identifiedExpenses,
            BigDecimal periodDifference,
            long unresolvedExpenseGroups,
            long unresolvedSaleGroups,
            String interpretation,
            String allocationPolicy) { }

    public record Summary(
            UUID farmId,
            UUID batchId,
            String batchName,
            String batchStatus,
            LocalDateTime from,
            LocalDateTime to,
            HerdScope herd,
            FcrSection fcr,
            FeedingSection feeding,
            HealthSection health,
            FinancialSection financial) { }
}
