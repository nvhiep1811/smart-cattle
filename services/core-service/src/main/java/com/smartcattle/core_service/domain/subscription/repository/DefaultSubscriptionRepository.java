package com.smartcattle.core_service.domain.subscription.repository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionEnrollment;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionPolicyProperties;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EnforcementMode;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/** Joins onboarding and uses the same clock as effective-subscription lookup. */
@Repository @RequiredArgsConstructor
public class DefaultSubscriptionRepository implements FarmSubscriptionEnrollment {
    private final JdbcTemplate jdbc;
    private final SubscriptionPolicyProperties policyProperties;
    private final OwnerFreeAllocationRepository freeAllocations;
    @Transactional(propagation = Propagation.MANDATORY)
    public void enroll(UUID farmId) {
        if (farmId == null) throw new AppException(ErrorCode.INVALID_INPUT);
        if (freeAllocations.lockCreationPolicy() && !freeAllocations.hasDefaultProof(farmId)) {
            throw new AppException(ErrorCode.SUBSCRIPTION_REQUIRED);
        }
        int inserted = jdbc.update("""
                INSERT INTO farm_subscriptions(id, farm_id, service_plan_id, status, started_at, auto_renew)
                SELECT ?, ?, id, 'ACTIVE', ?, FALSE
                FROM service_plans WHERE is_default = TRUE AND status = 'ACTIVE' AND price = 0
                    AND (?=false OR (entitlement_policy IS NOT NULL AND entitlement_policy_revision>0))
                """, UUID.randomUUID(), farmId, Timestamp.from(Instant.now().truncatedTo(ChronoUnit.MICROS)),
                policyProperties.mode() == EnforcementMode.ENFORCE);
        if (inserted != 1) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
    }
}
