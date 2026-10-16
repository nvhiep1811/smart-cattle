package com.smartcattle.core_service.domain.subscription.entitlement;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class EntitlementReadinessRepository {
    private final JdbcTemplate jdbc;

    public Boolean legacyReviewed() {
        return jdbc.queryForObject("SELECT legacy_reviewed FROM subscription_entitlement_rollout WHERE id=1", Boolean.class);
    }

    public Long configuredDefaultCount() {
        return jdbc.queryForObject("""
                SELECT count(*) FROM service_plans WHERE is_default AND status='ACTIVE' AND price=0
                    AND entitlement_policy IS NOT NULL AND entitlement_policy_revision>0
                    AND subscription_entitlement_policy_valid(entitlement_policy)
                    AND entitlement_policy->>'schemaVersion'='2'
                """, Long.class);
    }

    public Boolean hasUnconfiguredOfferedPolicy() {
        return jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM service_plans WHERE status='ACTIVE' AND NOT is_default AND price>0
                    AND (entitlement_policy IS NULL OR entitlement_policy_revision<=0
                        OR NOT subscription_entitlement_policy_valid(entitlement_policy)
                        OR entitlement_policy->>'schemaVersion'<>'2'))
                """, Boolean.class);
    }
}
