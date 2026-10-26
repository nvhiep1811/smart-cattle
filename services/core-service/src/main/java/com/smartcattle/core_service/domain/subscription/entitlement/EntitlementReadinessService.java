package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.ReadinessReport;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.CoverageIssue;
import java.util.ArrayList;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class EntitlementReadinessService {
    private final EntitlementReadinessRepository queries;
    private final LegacyEntitlementReviewService legacy;

    @Transactional(readOnly = true)
    public ReadinessReport validate() {
        var blockers = new ArrayList<>(legacy.inspect().blockers());
        if (!Boolean.TRUE.equals(queries.legacyReviewed())) {
            blockers.add(new CoverageIssue(null, null, "LEGACY_REVIEW_REQUIRED"));
        }
        if (queries.configuredDefaultCount() != 1L) {
            blockers.add(new CoverageIssue(null, null, "UNCONFIGURED_DEFAULT_POLICY"));
        }
        if (Boolean.TRUE.equals(queries.hasUnconfiguredOfferedPolicy())) {
            blockers.add(new CoverageIssue(null, null, "UNCONFIGURED_OFFERED_POLICY"));
        }
        return new ReadinessReport(blockers.isEmpty(), blockers.stream().distinct().toList());
    }
}
