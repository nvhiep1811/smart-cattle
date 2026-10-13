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
public class SubscriptionExpiryReminderRepository {
    private final JdbcTemplate jdbc;

    public List<Candidate> due(Instant horizon, Instant now, Candidate cursor, int limit) {
        String sql = """
                SELECT s.id,s.farm_id,s.expires_at FROM farm_subscriptions s
                JOIN service_plans p ON p.id=s.service_plan_id
                WHERE s.status='ACTIVE' AND p.is_default=false AND s.expires_at>? AND s.expires_at<=?
                """ + (cursor == null ? "" : " AND (s.expires_at,s.id)>(?,?) ")
                + " ORDER BY s.expires_at,s.id LIMIT ?";
        Object[] args = cursor == null
                ? new Object[]{Timestamp.from(now), Timestamp.from(horizon), limit}
                : new Object[]{Timestamp.from(now), Timestamp.from(horizon),
                        Timestamp.from(cursor.expiryAt()), cursor.id(), limit};
        return jdbc.query(sql, (rs, row) -> new Candidate(rs.getObject("id", UUID.class),
                rs.getObject("farm_id", UUID.class), rs.getTimestamp("expires_at").toInstant()), args);
    }

    public void lockFarm(UUID farmId) {
        jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farmId);
    }

    public List<Active> lockActive(UUID id, UUID farmId) {
        return jdbc.query("""
                SELECT s.id,s.service_plan_id,s.expires_at,p.is_default
                FROM farm_subscriptions s JOIN service_plans p ON p.id=s.service_plan_id
                WHERE s.id=? AND s.farm_id=? AND s.status='ACTIVE' FOR UPDATE OF s
                """, (rs, row) -> new Active(rs.getObject("id", UUID.class),
                rs.getObject("service_plan_id", UUID.class), rs.getTimestamp("expires_at").toInstant(),
                rs.getBoolean("is_default")), id, farmId);
    }

    public Boolean hasFuturePaidRights(UUID farmId, Timestamp expiryAt) {
        return jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM farm_subscription_changes
                  WHERE farm_id=? AND status IN ('SCHEDULED','RETRYABLE') AND expires_at>?)
                """, Boolean.class, farmId, expiryAt);
    }

    public Boolean hasPendingCancellation(UUID farmId, UUID subscriptionId) {
        return jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM farm_subscription_cancellations
                  WHERE farm_id=? AND subscription_id=? AND status='SCHEDULED')
                """, Boolean.class, farmId, subscriptionId);
    }

    public record Candidate(UUID id, UUID farmId, Instant expiryAt) { }

    public record Active(UUID id, UUID planId, Instant expiryAt, boolean defaultPlan) { }
}
