package com.smartcattle.core_service.domain.farm.repository;

import com.smartcattle.core_service.common.exception.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.util.UUID;

/** SQL adapter joining the onboarding transaction; paid billing is implemented later. */
@Repository @RequiredArgsConstructor
public class DefaultSubscriptionRepository {
    private final JdbcTemplate jdbc;
    public void enroll(UUID farmId) {
        int inserted = jdbc.update("""
                INSERT INTO farm_subscriptions(id, farm_id, service_plan_id, status, started_at, auto_renew)
                SELECT ?, ?, id, 'ACTIVE', CURRENT_TIMESTAMP, FALSE
                FROM service_plans WHERE is_default = TRUE AND status = 'ACTIVE' AND price = 0
                """, UUID.randomUUID(), farmId);
        if (inserted != 1) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
    }
}
