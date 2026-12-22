package com.smartcattle.core_service.domain.sales.policy;

import com.smartcattle.core_service.domain.sales.dto.SalePlanDtos.Reason;
import com.smartcattle.core_service.domain.sales.repository.SaleWithdrawalRepository;
import com.smartcattle.core_service.domain.sales.repository.SaleWithdrawalRepository.TreatmentEvidence;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;

/**
 * Food-safety withdrawal policy for live animal sales and sale plans.
 * Kept separate from {@link SaleChronologyPolicy} so non-commercial mortality/exit flows are never blocked.
 */
@Component
@RequiredArgsConstructor
public class SaleWithdrawalPolicy {
    public static final String CODE_ONGOING_TREATMENT = "ACTIVE_TREATMENT_INCOMPLETE";
    public static final String CODE_UNKNOWN_WITHDRAWAL = "WITHDRAWAL_PERIOD_UNKNOWN";
    public static final String CODE_WITHDRAWAL_ACTIVE = "WITHDRAWAL_PERIOD_ACTIVE";
    public static final String CODE_PENDING_REVIEW = "URGENT_HEALTH_REVIEW_PENDING";

    private final SaleWithdrawalRepository repository;

    public record CattleClearance(boolean safe, String reasonCode, LocalDateTime clearAt) { }

    /** Current review state, not the historical boarding time, gates the owner's decision. */
    public void requireUrgentReviewsResolved(UUID farm, Collection<UUID> cattleIds) {
        available(repository.pendingUrgentReviews(farm, cattleIds).isEmpty(),
                "Review urgent cattle readings before confirming the sale");
    }

    public Map<UUID, CattleClearance> deliveryClearances(UUID farm, Map<UUID, LocalDateTime> boardedAt) {
        var result = clearances(farm, boardedAt);
        for (UUID id : repository.pendingUrgentReviews(farm, boardedAt.keySet())) {
            if (result.get(id).safe()) result.put(id, new CattleClearance(false, CODE_PENDING_REVIEW, null));
        }
        return result;
    }

    public void requireClearForSale(UUID farm, Collection<UUID> cattleIds, LocalDateTime soldAt) {
        if (cattleIds == null || cattleIds.isEmpty()) {
            return;
        }
        Map<UUID, List<TreatmentEvidence>> grouped = groupByCattle(repository.activeTreatments(farm, cattleIds));
        for (UUID cattleId : cattleIds.stream().distinct().sorted().toList()) {
            CattleClearance status = evaluateAtTimestamp(grouped.getOrDefault(cattleId, List.of()), soldAt);
            if (!status.safe()) {
                String message = switch (status.reasonCode()) {
                    case CODE_ONGOING_TREATMENT -> "Cattle " + cattleId + " has an ongoing uncompleted treatment and cannot be sold";
                    case CODE_UNKNOWN_WITHDRAWAL -> "Cattle " + cattleId + " has a treatment with an unknown withdrawal period and cannot be sold";
                    default -> "Cattle " + cattleId + " is within its medication withdrawal period until " + status.clearAt();
                };
                available(false, message);
            }
        }
    }

    /** Each cow's clearance at its own time (a cow on a sale run's truck: the time it boarded). */
    public Map<UUID, CattleClearance> clearances(UUID farm, Map<UUID, LocalDateTime> at) {
        if (at.isEmpty()) return Map.of();
        Map<UUID, List<TreatmentEvidence>> grouped = groupByCattle(repository.activeTreatments(farm, at.keySet()));
        var out = new java.util.HashMap<UUID, CattleClearance>();
        at.forEach((cattle, time) -> out.put(cattle, evaluateAtTimestamp(grouped.getOrDefault(cattle, List.of()), time)));
        return out;
    }

    public void requireReadyClearance(UUID farm, Collection<UUID> readyCattleIds, LocalDate expectedSaleDate) {
        if (readyCattleIds == null || readyCattleIds.isEmpty()) {
            return;
        }
        Map<UUID, List<TreatmentEvidence>> grouped = groupByCattle(repository.activeTreatments(farm, readyCattleIds));
        for (UUID cattleId : readyCattleIds.stream().distinct().sorted().toList()) {
            CattleClearance status = evaluateForPlanDate(grouped.getOrDefault(cattleId, List.of()), expectedSaleDate);
            if (!status.safe()) {
                String message = switch (status.reasonCode()) {
                    case CODE_ONGOING_TREATMENT -> "Cattle " + cattleId + " has an ongoing uncompleted treatment and cannot be marked READY for sale";
                    case CODE_UNKNOWN_WITHDRAWAL -> "Cattle " + cattleId + " has an unknown withdrawal period and cannot be marked READY for sale";
                    default -> "Cattle " + cattleId + " will still be in medication withdrawal on " + expectedSaleDate + " (clears " + status.clearAt() + ")";
                };
                available(false, message);
            }
        }
    }

    public List<Reason> planReasons(UUID farm, Collection<UUID> plannedOrReadyCattleIds, LocalDate expectedSaleDate) {
        if (plannedOrReadyCattleIds == null || plannedOrReadyCattleIds.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<TreatmentEvidence>> grouped = groupByCattle(repository.activeTreatments(farm, plannedOrReadyCattleIds));
        List<Reason> reasons = new ArrayList<>();
        for (UUID cattleId : plannedOrReadyCattleIds.stream().distinct().toList()) {
            CattleClearance status = evaluateForPlanDate(grouped.getOrDefault(cattleId, List.of()), expectedSaleDate);
            if (!status.safe()) {
                reasons.add(new Reason(status.reasonCode(), cattleId));
            }
        }
        return List.copyOf(reasons);
    }

    public static CattleClearance evaluateAtTimestamp(List<TreatmentEvidence> treatments, LocalDateTime at) {
        CattleClearance resolved = resolveClearance(treatments);
        if (!resolved.safe()) {
            return resolved;
        }
        if (resolved.clearAt() != null && at.isBefore(resolved.clearAt())) {
            return new CattleClearance(false, CODE_WITHDRAWAL_ACTIVE, resolved.clearAt());
        }
        return resolved;
    }

    public static CattleClearance evaluateForPlanDate(List<TreatmentEvidence> treatments, LocalDate expectedSaleDate) {
        CattleClearance resolved = resolveClearance(treatments);
        if (!resolved.safe()) {
            return resolved;
        }
        if (resolved.clearAt() != null && expectedSaleDate != null && expectedSaleDate.isBefore(resolved.clearAt().toLocalDate())) {
            return new CattleClearance(false, CODE_WITHDRAWAL_ACTIVE, resolved.clearAt());
        }
        return resolved;
    }

    private static CattleClearance resolveClearance(List<TreatmentEvidence> treatments) {
        if (treatments == null || treatments.isEmpty()) {
            return new CattleClearance(true, null, null);
        }
        LocalDateTime maxClearAt = null;
        for (TreatmentEvidence t : treatments) {
            if (t.endedAt() == null) {
                return new CattleClearance(false, CODE_ONGOING_TREATMENT, null);
            }
            if ((t.hasMedication() && t.withdrawalDays() == null)
                    || (t.withdrawalDays() != null && t.withdrawalDays() < 0)) {
                return new CattleClearance(false, CODE_UNKNOWN_WITHDRAWAL, null);
            }
            int days = t.withdrawalDays() == null ? 0 : t.withdrawalDays();
            LocalDateTime clearAt = t.endedAt().plusDays(days);
            if (maxClearAt == null || clearAt.isAfter(maxClearAt)) {
                maxClearAt = clearAt;
            }
        }
        return new CattleClearance(true, null, maxClearAt);
    }

    private static Map<UUID, List<TreatmentEvidence>> groupByCattle(List<TreatmentEvidence> rows) {
        Map<UUID, List<TreatmentEvidence>> grouped = new LinkedHashMap<>();
        for (TreatmentEvidence row : rows) {
            grouped.computeIfAbsent(row.cattleId(), ignored -> new ArrayList<>()).add(row);
        }
        return grouped;
    }
}
