package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EffectivePolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyState;
import com.smartcattle.core_service.domain.subscription.repository.OwnerFreeAllocationRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class EntitlementResolver {
    private final JdbcTemplate jdbc;
    private final EntitlementPolicyCodec codec;
    private final OwnerFreeAllocationRepository freeAllocations;

    // This read-only assessment may be handled nonblockingly in OBSERVE. The enforcing writer
    // still rolls back on its own denial; SQL/connection failures retain ordinary rollback semantics.
    @Transactional(readOnly = true, noRollbackFor = AppException.class)
    public EffectivePolicy resolve(UUID farm, Instant at) {
        if (farm == null || at == null) throw new AppException(ErrorCode.INVALID_INPUT);
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM farms WHERE id=?)", Boolean.class, farm))) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        try {
            var applicable = jdbc.query("""
                    SELECT t.service_plan_id,t.effective_at,t.expires_at,t.policy_snapshot,t.policy_revision,t.policy_origin,
                        EXISTS(SELECT 1 FROM subscription_entitlement_legacy_inventory i
                            WHERE i.farm_id=t.farm_id AND i.service_plan_id=t.service_plan_id
                            AND ((t.source_order_id IS NOT NULL AND i.source_order_id=t.source_order_id)
                                OR (t.source_order_id IS NULL AND i.source_kind='SUBSCRIPTION'
                                    AND i.subscription_id=t.subscription_id AND t.effective_at>=i.effective_at AND t.expires_at<=i.expires_at)))
                            AS captured_legacy
                    FROM farm_entitlement_terms t WHERE t.farm_id=? AND t.effective_at<=? AND t.expires_at>?
                        AND (t.converted_at IS NULL OR t.converted_at>?)
                    ORDER BY t.effective_at,t.id LIMIT 2
                    """, (rs, row) -> {
                    if ("LEGACY_COMPAT".equals(rs.getString("policy_origin")) && !rs.getBoolean("captured_legacy")) {
                        throw unavailable();
                    }
                    return new EffectivePolicy(farm, rs.getObject("service_plan_id", UUID.class),
                    PolicyState.valueOf(rs.getString("policy_origin")), rs.getString("policy_snapshot") == null ? null
                        : new PolicySnapshot(rs.getObject("service_plan_id", UUID.class), rs.getLong("policy_revision"),
                            codec.decode(rs.getString("policy_snapshot"))),
                    rs.getTimestamp("effective_at").toInstant(), rs.getTimestamp("expires_at").toInstant());
                },
                    farm, Timestamp.from(at), Timestamp.from(at), Timestamp.from(at));
            if (applicable.size() > 1) throw unavailable();
            if (!applicable.isEmpty()) return applicable.getFirst();
            // Missing paid coverage must be reviewed/backfilled, never silently downgraded to free rights.
            boolean uncoveredPaid = Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM farm_subscriptions s JOIN service_plans p ON p.id=s.service_plan_id
                        WHERE s.farm_id=? AND p.is_default=false AND s.started_at<=?
                        AND (s.expires_at IS NULL OR s.expires_at>?))
                    OR EXISTS(SELECT 1 FROM farm_subscription_changes c
                        WHERE c.farm_id=? AND c.status IN ('SCHEDULED','RETRYABLE','APPLIED') AND c.effective_at<=? AND c.expires_at>?)
                    """, Boolean.class, farm, Timestamp.from(at), Timestamp.from(at), farm, Timestamp.from(at), Timestamp.from(at)));
            if (uncoveredPaid) throw unavailable();
            if (freeAllocations.policyActive() && !freeAllocations.hasDefaultProof(farm)) {
                throw new AppException(ErrorCode.SUBSCRIPTION_REQUIRED);
            }
            var defaults = jdbc.query("""
                    SELECT id,entitlement_policy,entitlement_policy_revision FROM service_plans
                    WHERE is_default=true AND status='ACTIVE' AND price=0
                    """, (rs, row) -> new EffectivePolicy(farm, rs.getObject("id", UUID.class),
                    rs.getString("entitlement_policy") == null ? PolicyState.UNCONFIGURED : PolicyState.EXPLICIT,
                    rs.getString("entitlement_policy") == null ? null
                        : new PolicySnapshot(rs.getObject("id", UUID.class), rs.getLong("entitlement_policy_revision"),
                            codec.decode(rs.getString("entitlement_policy"))), null, null));
            if (defaults.size() != 1) throw unavailable();
            return defaults.getFirst();
        } catch (AppException failure) {
            if (failure.getErrorCode() == ErrorCode.SERVICE_UNAVAILABLE
                    || failure.getErrorCode() == ErrorCode.SUBSCRIPTION_REQUIRED) throw failure;
            throw unavailable();
        } catch (IllegalArgumentException failure) {
            throw unavailable();
        }
    }

    private AppException unavailable() {
        return new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Purchased entitlement coverage requires review");
    }
}
