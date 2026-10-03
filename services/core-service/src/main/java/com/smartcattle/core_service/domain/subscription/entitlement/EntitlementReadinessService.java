package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.ReadinessReport;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.CoverageIssue;
import java.util.ArrayList;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class EntitlementReadinessService {
    private final JdbcTemplate jdbc;
    private final LegacyEntitlementReviewService legacy;

    @Transactional(readOnly = true)
    public ReadinessReport validate() {
        var blockers = new ArrayList<>(legacy.inspect().blockers());
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT legacy_reviewed FROM subscription_entitlement_rollout WHERE id=1", Boolean.class))) {
            blockers.add(new CoverageIssue(null, null, "LEGACY_REVIEW_REQUIRED"));
        }
        if (jdbc.queryForObject("""
                SELECT count(*) FROM service_plans WHERE is_default AND status='ACTIVE' AND price=0
                    AND entitlement_policy IS NOT NULL AND entitlement_policy_revision>0
                    AND subscription_entitlement_policy_valid(entitlement_policy)
                    AND entitlement_policy->>'schemaVersion'='2'
                """, Long.class) != 1L) {
            blockers.add(new CoverageIssue(null, null, "UNCONFIGURED_DEFAULT_POLICY"));
        }
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM service_plans WHERE status='ACTIVE' AND NOT is_default AND price>0
                    AND (entitlement_policy IS NULL OR entitlement_policy_revision<=0
                        OR NOT subscription_entitlement_policy_valid(entitlement_policy)
                        OR entitlement_policy->>'schemaVersion'<>'2'))
                """, Boolean.class))) {
            blockers.add(new CoverageIssue(null, null, "UNCONFIGURED_OFFERED_POLICY"));
        }
        return new ReadinessReport(blockers.isEmpty(), blockers.stream().distinct().toList());
    }
}
