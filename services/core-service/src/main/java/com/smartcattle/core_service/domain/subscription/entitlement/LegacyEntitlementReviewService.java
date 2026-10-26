package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.domain.subscription.entitlement.LegacyEntitlementReviewRepository.Candidate;
import com.smartcattle.core_service.domain.subscription.entitlement.LegacyEntitlementReviewRepository.ExplicitSnapshot;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.CoverageIssue;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.LegacyCoverageReport;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Internal maintenance boundary; deliberately not exposed as a tenant HTTP mutation. */
@Service
@RequiredArgsConstructor
public class LegacyEntitlementReviewService {
    private final LegacyEntitlementReviewRepository queries;
    private final EntitlementPolicyCodec codec;

    @Transactional(readOnly = true)
    public LegacyCoverageReport inspect() {
        return assess().report();
    }

    @Transactional
    public LegacyCoverageReport review() {
        // Maintenance only: serialize reviews, then use the same farm lock as all
        // paid coverage writers. No order/provider state is changed by this method.
        queries.lockRollout();
        queries.lockFarms();
        Assessment assessment = assess();
        if (!assessment.report().blockers().isEmpty()) {
            throw new AppException(ErrorCode.CONFLICT, "Legacy purchased coverage requires reconciliation");
        }
        for (Candidate term : assessment.candidates()) {
            queries.insertLegacyTerm(UUID.randomUUID(), term.farm(), term.plan(), term.subscription(), term.order(),
                    Timestamp.from(term.start()), Timestamp.from(term.end()));
        }
        queries.markInventoryReviewed(Timestamp.from(Instant.now()));
        Assessment finalCoverage = assess();
        if (!finalCoverage.report().blockers().isEmpty()) {
            throw new AppException(ErrorCode.CONFLICT, "Purchased coverage changed during legacy review");
        }
        queries.markLegacyReviewed();
        return finalCoverage.report();
    }

    private Assessment assess() {
        Instant now = Instant.now();
        List<CoverageIssue> blockers = new ArrayList<>();
        Instant cutoff = queries.migrationCutoff().toInstant();
        List<Candidate> candidates = queries.candidates();
        blockers.addAll(queries.indefiniteCoverage());
        // Renewal may move a prepaid change before review. Preserve its live
        // scheduled start, but require exactly the captured purchased duration.
        blockers.addAll(queries.mismatchedChangeEvidence());
        blockers.addAll(queries.overlappingCoverage());
        // A change/order identity can represent exactly one period, unlike a folded
        // subscription which may need several legacy gaps around explicit renewals.
        blockers.addAll(queries.ambiguousOrderCoverage());
        blockers.addAll(queries.uncoveredPaidCoverage(Timestamp.from(now), Timestamp.from(now),
                Timestamp.from(now), Timestamp.from(now)));
        blockers.addAll(queries.unconfiguredOrders());
        blockers.addAll(queries.uncapturedLegacyOrders());
        blockers.addAll(queries.uncapturedLegacyTerms());
        for (ExplicitSnapshot snapshot : queries.inspectExplicitSnapshots()) {
            try { codec.decode(snapshot.policy()); }
            catch (RuntimeException invalid) {
                blockers.add(new CoverageIssue(snapshot.farm(), snapshot.order(), "INVALID_EXPLICIT_SNAPSHOT"));
            }
        }
        long terms = queries.termCount() + candidates.size();
        long dispatches = queries.dispatchedOrderCount();
        return new Assessment(new LegacyCoverageReport(cutoff, terms, dispatches, blockers.stream().distinct().toList()), candidates);
    }

    private record Assessment(LegacyCoverageReport report, List<Candidate> candidates) {}
}
