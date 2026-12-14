package com.smartcattle.core_service.domain.subscription.repository;

import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.smartcattle.core_service.domain.notifications.api.NotificationResourceAuthority;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class OwnerSubscriptionNoticeRepository implements NotificationResourceAuthority {
    private final JdbcTemplate jdbc;

    public record Recipient(UUID farm, UUID membership) {}
    public record Term(UUID id, UUID plan, String name, Integer cows, Instant end, int billingPeriodMonths, int schemaVersion) {
        public Term(UUID id, UUID plan, String name, int cows, Instant end) {
            this(id, plan, name, cows, end, 12, 3);
        }
    }

    public List<UUID> due(Instant now, Instant horizon, UUID after, int limit) {
        return jdbc.query("""
                SELECT DISTINCT t.owner_user_id FROM owner_plan_terms t
                WHERE t.price_vnd>0 AND t.effective_at<=? AND t.expires_at<=?
                  AND (?::uuid IS NULL OR t.owner_user_id>?)
                  AND (t.converted_at IS NULL OR t.converted_at>=t.expires_at)
                  AND NOT EXISTS (SELECT 1 FROM owner_plan_terms newer WHERE newer.owner_user_id=t.owner_user_id
                      AND newer.price_vnd>0 AND newer.effective_at>t.effective_at AND newer.effective_at<=?)
                  AND NOT EXISTS (SELECT 1 FROM owner_subscription_notice_receipts r
                      WHERE r.owner_user_id=t.owner_user_id AND r.term_id=t.id AND r.code='SUBSCRIPTION_RETURNED_TO_FREE')
                ORDER BY t.owner_user_id LIMIT ?
                """, (row, index) -> row.getObject(1, UUID.class), Timestamp.from(now), Timestamp.from(horizon),
                after, after, Timestamp.from(now), limit);
    }

    public Optional<Term> latestPaid(UUID owner, Instant now) {
        return jdbc.query("""
                SELECT t.id,t.service_plan_id,p.name,t.herd_size,t.expires_at,
                       t.billing_period_months,(t.policy_snapshot->>'schemaVersion')::int AS schema_version
                FROM owner_plan_terms t JOIN service_plans p ON p.id=t.service_plan_id
                WHERE t.owner_user_id=? AND t.price_vnd>0 AND t.effective_at<=? AND t.expires_at IS NOT NULL
                  AND (t.converted_at IS NULL OR t.converted_at>=t.expires_at)
                ORDER BY t.effective_at DESC LIMIT 1
                """, (row, index) -> new Term(row.getObject(1, UUID.class), row.getObject(2, UUID.class),
                        row.getString(3), row.getObject(4, Integer.class), row.getTimestamp(5).toInstant(),
                        row.getInt(6), row.getInt(7)), owner, Timestamp.from(now))
                .stream().findFirst();
    }

    public boolean hasPaidSuccessor(UUID owner, Instant end) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM owner_plan_terms WHERE owner_user_id=? AND price_vnd>0
                  AND effective_at>=? AND LEAST(expires_at,converted_at)>effective_at)
                """, Boolean.class, owner, Timestamp.from(end)));
    }

    public Optional<Recipient> recipient(UUID owner, UUID farm) {
        return jdbc.query("""
                SELECT f.id,m.id FROM farm_memberships m JOIN farms f ON f.id=m.farm_id
                JOIN users u ON u.id=m.user_id WHERE m.user_id=? AND m.farm_role='FARM_OWNER'
                  AND m.status='ACTIVE' AND f.status='ACTIVE' AND u.enabled
                  AND (?::uuid IS NULL OR f.id=?)
                ORDER BY f.created_at,f.id LIMIT 1
                """, (row, index) -> new Recipient(row.getObject(1, UUID.class), row.getObject(2, UUID.class)),
                owner, farm, farm).stream().findFirst();
    }

    public void lockFarm(UUID farm) {
        jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farm);
    }

    public boolean record(UUID owner, UUID term, Code code, String occurrence) {
        return jdbc.update("""
                INSERT INTO owner_subscription_notice_receipts(owner_user_id,term_id,code,occurrence)
                VALUES (?,?,?,?) ON CONFLICT DO NOTHING
                """, owner, term, code.name(), occurrence) == 1;
    }

    @Override
    public Set<Code> codes() {
        return Set.of(Code.SUBSCRIPTION_UPGRADED, Code.SUBSCRIPTION_DOWNGRADE_SCHEDULED,
                Code.SUBSCRIPTION_DOWNGRADE_CANCELLED, Code.SUBSCRIPTION_EXPIRY_REMINDER,
                Code.SUBSCRIPTION_GRACE_STARTED, Code.SUBSCRIPTION_RETURNED_TO_FREE, Code.SUBSCRIPTION_OVER_LIMIT);
    }

    @Override
    public boolean isCurrent(NotificationEvent event) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM owner_plan_terms t JOIN farm_memberships m ON m.user_id=t.owner_user_id
                    JOIN farms f ON f.id=m.farm_id JOIN users u ON u.id=m.user_id
                    WHERE t.id=? AND m.user_id=? AND m.id=? AND f.id=? AND m.farm_role='FARM_OWNER'
                      AND m.status='ACTIVE' AND f.status='ACTIVE' AND u.enabled
                      AND (NOT ? OR NOT EXISTS (SELECT 1 FROM owner_plan_terms next
                          WHERE next.owner_user_id=t.owner_user_id AND next.price_vnd>0
                            AND next.effective_at>=t.expires_at
                            AND LEAST(next.expires_at,next.converted_at)>next.effective_at)))
                """, Boolean.class, event.resourceId(), event.recipientUserId(), event.recipientMembershipId(),
                event.farmId(), event.code() == Code.SUBSCRIPTION_EXPIRY_REMINDER));
    }
}
