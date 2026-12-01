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

    /**
     * What the FCR was computed over: animals that joined, were sold, died or were culled, or moved out inside the
     * period, deaths and culls without a weighing since joining (counted as no gain), and the animals still missing an
     * in-weight (FROM) or out-weight (TO) on their boundary day.
     */
    public record FcrBasis(
            long animals,
            long joined,
            long sold,
            long exited,
            long movedOut,
            long exitedWithoutWeighing,
            List<MissingWeight> missingWeights,
            List<OpenFeedTask> openFeedTasks) {
        public FcrBasis(
                long animals,
                long joined,
                long sold,
                long exited,
                long movedOut,
                long exitedWithoutWeighing,
                List<MissingWeight> missingWeights) {
            this(animals, joined, sold, exited, movedOut, exitedWithoutWeighing, missingWeights, List.of());
        }
    }

    public record MissingWeight(UUID cattleId, String side) { }

    public record OpenFeedTask(UUID workTaskId, LocalDateTime scheduledAt, String assigneeName, String state) { }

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
            FinancialSection financial,
            FcrBasis fcrBasis,
            /** The owner's close of exactly this period (null: not closed). */
            com.smartcattle.core_service.domain.operations.fcr.FcrCloseDtos.Close closed,
            /** Feed logs of the period booked or cancelled after it was closed. */
            List<com.smartcattle.core_service.domain.operations.fcr.FcrCloseDtos.LateChange> lateChanges) {
        public Summary(UUID farmId, UUID batchId, String batchName, String batchStatus, LocalDateTime from,
                       LocalDateTime to, HerdScope herd, FcrSection fcr, FeedingSection feeding, HealthSection health,
                       FinancialSection financial, FcrBasis fcrBasis) {
            this(farmId, batchId, batchName, batchStatus, from, to, herd, fcr, feeding, health, financial, fcrBasis,
                    null, List.of());
        }

        public Summary withClose(com.smartcattle.core_service.domain.operations.fcr.FcrCloseDtos.Close close,
                                 List<com.smartcattle.core_service.domain.operations.fcr.FcrCloseDtos.LateChange> changes) {
            return new Summary(farmId, batchId, batchName, batchStatus, from, to, herd, fcr, feeding, health, financial,
                    fcrBasis, close, List.copyOf(changes));
        }
    }
}
