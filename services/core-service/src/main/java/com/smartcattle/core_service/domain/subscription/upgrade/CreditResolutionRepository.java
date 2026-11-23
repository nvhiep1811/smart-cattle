package com.smartcattle.core_service.domain.subscription.upgrade;

import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementPolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
@Transactional(propagation=Propagation.MANDATORY)
class CreditResolutionRepository {
    private final JdbcTemplate jdbc;
    private final EntitlementPolicyCodec codec;
    record Offer(UUID id, EntitlementPolicy policy) { }

    boolean activeFarm(UUID farm) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT status='ACTIVE' FROM farms WHERE id=?",Boolean.class,farm));
    }

    /** A bounded query page, not a commercial limit on the number of available offers. */
    List<Offer> offersAfter(UUID cursor) {
        return jdbc.query("""
                SELECT id,entitlement_policy FROM service_plans WHERE status='ACTIVE' AND is_default=false
                  AND currency='VND' AND price>0 AND price<=9007199254740991 AND price=trunc(price)
                  AND billing_period_months>0 AND entitlement_policy IS NOT NULL AND entitlement_policy_revision>0
                  AND entitlement_policy->>'schemaVersion'='2' AND (CAST(? AS uuid) IS NULL OR id>CAST(? AS uuid))
                ORDER BY id LIMIT 100 FOR SHARE
                """,(r,n)->new Offer(r.getObject("id",UUID.class),codec.decode(r.getString("entitlement_policy"))),cursor,cursor);
    }
}
