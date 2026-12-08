package com.smartcattle.core_service.domain.subscription.repository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.api.OwnerRegistrationEnrollment;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
public class OwnerFreeTermGrant implements OwnerRegistrationEnrollment {
    private final JdbcTemplate jdbc;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void grantFreeTerm(UUID owner) {
        grantFreeTerm(owner, null);
    }

    void grantFreeTerm(UUID owner, UUID farm) {
        int allocated = jdbc.update("""
                INSERT INTO owner_free_allocations(owner_user_id,farm_id)
                VALUES (?,?) ON CONFLICT(owner_user_id) DO NOTHING
                """, owner, farm);
        if (allocated == 0) return;

        Instant startedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        int granted = jdbc.update("""
                INSERT INTO owner_plan_terms(id,owner_user_id,service_plan_id,herd_size,price_vnd,effective_at,policy_snapshot,policy_revision)
                SELECT ?,?,o.plan_id,o.cows,0,?,o.policy,o.revision FROM owner_free_offer o
                WHERE NOT EXISTS (SELECT 1 FROM owner_plan_terms WHERE owner_user_id=?)
                """, UUID.randomUUID(), owner, Timestamp.from(startedAt), owner);
        if (granted == 0 && !Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM owner_plan_terms WHERE owner_user_id=?)
                """, Boolean.class, owner))) {
            throw new AppException(ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE, "The active default plan requires a valid free formula");
        }
    }
}
