package com.smartcattle.core_service.domain.subscription.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class SubscriptionCancellationActivationRepository {
    private final JdbcTemplate jdbc;

    public void setLocalLockTimeout() {
        jdbc.execute("SET LOCAL lock_timeout = '1s'");
    }

    public List<Active> lockActive(UUID farmId) {
        return jdbc.query("SELECT id,expires_at FROM farm_subscriptions WHERE farm_id=? AND status='ACTIVE' FOR UPDATE",
                (rs, row) -> new Active(rs.getObject("id", UUID.class), rs.getTimestamp("expires_at") == null
                        ? null : rs.getTimestamp("expires_at").toInstant()), farmId);
    }

    public List<UUID> lockDefaultPlans() {
        return jdbc.query("SELECT id FROM service_plans WHERE is_default=true AND status='ACTIVE' AND price=0 FOR SHARE",
                (rs, row) -> rs.getObject("id", UUID.class));
    }

    public int expire(UUID id) {
        return jdbc.update("UPDATE farm_subscriptions SET status='EXPIRED',auto_renew=false WHERE id=?", id);
    }

    public int insertDefault(UUID id, UUID farmId, UUID planId, Timestamp effectiveAt) {
        return jdbc.update("""
                INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at,auto_renew)
                VALUES (?,?,?,'ACTIVE',?,false)
                """, id, farmId, planId, effectiveAt);
    }

    public record Active(UUID id, Instant expiresAt) { }
}
