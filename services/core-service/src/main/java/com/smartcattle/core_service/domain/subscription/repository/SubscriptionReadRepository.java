package com.smartcattle.core_service.domain.subscription.repository;

import com.smartcattle.core_service.domain.subscription.dto.ActiveSubscriptionDto;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class SubscriptionReadRepository {
    private final JdbcTemplate jdbc;

    public Optional<ActiveSubscriptionDto> findActive(UUID farmId, Instant at) {
        // An inactive catalog offer does not revoke an existing subscription.
        return jdbc.query("""
                SELECT s.id, s.farm_id, s.service_plan_id, p.code, p.name,
                       s.started_at, s.expires_at, s.auto_renew
                FROM farm_subscriptions s
                JOIN service_plans p ON p.id = s.service_plan_id
                WHERE s.farm_id = ? AND s.status = 'ACTIVE'
                  AND s.started_at <= ? AND (s.expires_at IS NULL OR s.expires_at > ?)
                """, (rs, row) -> {
                    Timestamp expiresAt = rs.getTimestamp("expires_at");
                    return new ActiveSubscriptionDto(rs.getObject("id", UUID.class),
                            rs.getObject("farm_id", UUID.class), rs.getObject("service_plan_id", UUID.class),
                            rs.getString("code"), rs.getString("name"), rs.getTimestamp("started_at").toInstant(),
                            expiresAt == null ? null : expiresAt.toInstant(), rs.getBoolean("auto_renew"));
                }, farmId, Timestamp.from(at), Timestamp.from(at)).stream().findFirst();
    }
}
