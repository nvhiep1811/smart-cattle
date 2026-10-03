package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.stereotype.Service;

/** Activates paid plan changes only when their previously recorded effective time arrives. */
@Service
@RequiredArgsConstructor
@Slf4j
public class SubscriptionChangeActivationService {
    private static final int BATCH_LIMIT = 50;

    private final JdbcTemplate jdbc;
    private final PlatformTransactionManager transactionManager;
    private final SubscriptionLifecycleEmailPublisher emails;

    public void activateDue() {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        DueChange cursor = null;
        while (true) {
            List<DueChange> batch = cursor == null
                    ? jdbc.query("""
                        SELECT id,farm_id,effective_at FROM farm_subscription_changes
                        WHERE status='SCHEDULED' AND effective_at<=CURRENT_TIMESTAMP
                        ORDER BY farm_id,effective_at,id LIMIT ?
                        """, (rs, row) -> new DueChange(rs.getObject("id", UUID.class),
                            rs.getObject("farm_id", UUID.class), rs.getTimestamp("effective_at").toInstant()),
                        BATCH_LIMIT)
                    : jdbc.query("""
                        SELECT id,farm_id,effective_at FROM farm_subscription_changes
                        WHERE status='SCHEDULED' AND effective_at<=CURRENT_TIMESTAMP
                            AND (farm_id,effective_at,id)>(?,?,?)
                        ORDER BY farm_id,effective_at,id LIMIT ?
                        """, (rs, row) -> new DueChange(rs.getObject("id", UUID.class),
                            rs.getObject("farm_id", UUID.class), rs.getTimestamp("effective_at").toInstant()),
                        cursor.farmId(), Timestamp.from(cursor.effectiveAt()), cursor.id(), BATCH_LIMIT);
            if (batch.isEmpty()) return;

            for (DueChange change : batch) {
                try {
                    transaction.executeWithoutResult(status -> activateOne(change.id()));
                } catch (RuntimeException failure) {
                    log.warn("Could not activate scheduled subscription change {}: {}", change.id(), failure.getMessage());
                }
            }
            if (batch.size() < BATCH_LIMIT) return;
            cursor = batch.getLast();
        }
    }

    private void activateOne(UUID changeId) {
        jdbc.execute("SET LOCAL lock_timeout = '1s'");
        var change = jdbc.query("""
                SELECT id,farm_id,service_plan_id,effective_at,expires_at,status
                FROM farm_subscription_changes WHERE id=?
                """, (rs, row) -> new Change(rs.getObject("id", UUID.class), rs.getObject("farm_id", UUID.class),
                rs.getObject("service_plan_id", UUID.class), rs.getTimestamp("effective_at").toInstant(),
                rs.getTimestamp("expires_at").toInstant(), rs.getString("status")), changeId)
                .stream().findFirst().orElse(null);
        if (change == null || !"SCHEDULED".equals(change.status())) return;
        jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, change.farmId());
        var locked = jdbc.query("SELECT status,effective_at,expires_at FROM farm_subscription_changes WHERE id=? FOR UPDATE",
                (rs, row) -> new Change(change.id(), change.farmId(), change.planId(), rs.getTimestamp("effective_at").toInstant(),
                        rs.getTimestamp("expires_at").toInstant(), rs.getString("status")), change.id())
                .stream().findFirst().orElse(null);
        if (locked == null || !"SCHEDULED".equals(locked.status())) return;

        Active active = jdbc.query("""
                SELECT s.id,s.service_plan_id,s.started_at,s.expires_at
                FROM farm_subscriptions s
                WHERE s.farm_id=? AND s.status='ACTIVE'
                FOR UPDATE
                """, (rs, row) -> new Active(rs.getObject("id", UUID.class), rs.getObject("service_plan_id", UUID.class),
                rs.getTimestamp("started_at").toInstant(), rs.getTimestamp("expires_at") == null ? null : rs.getTimestamp("expires_at").toInstant()),
                locked.farmId()).stream().findFirst().orElse(null);
        if (active != null && locked.planId().equals(active.planId())) {
            if (locked.effectiveAt().equals(active.expiresAt())) {
                jdbc.update("UPDATE farm_subscriptions SET expires_at=? WHERE id=? AND status='ACTIVE'",
                        Timestamp.from(locked.expiresAt()), active.id());
                markApplied(locked.id());
                emails.changeApplied(locked.farmId(), locked.id(), locked.planId(), locked.effectiveAt());
                return;
            }
        }
        if (active != null && (active.expiresAt() == null || active.expiresAt().isAfter(locked.effectiveAt()))) {
            throw new AppException(ErrorCode.CONFLICT, "Current subscription has not reached the scheduled change time");
        }
        if (active != null) {
            jdbc.update("UPDATE farm_subscriptions SET status='EXPIRED',expires_at=? WHERE id=? AND status='ACTIVE'",
                    Timestamp.from(locked.effectiveAt()), active.id());
        }
        jdbc.update("""
                INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at,expires_at,auto_renew)
                VALUES (?,?,?,'ACTIVE',?,?,FALSE)
                """, UUID.randomUUID(), locked.farmId(), locked.planId(), Timestamp.from(locked.effectiveAt()),
                Timestamp.from(locked.expiresAt()));
        markApplied(locked.id());
        emails.changeApplied(locked.farmId(), locked.id(), locked.planId(), locked.effectiveAt());
    }

    private void markApplied(UUID id) {
        jdbc.update("UPDATE farm_subscription_changes SET status='APPLIED',applied_at=? WHERE id=? AND status='SCHEDULED'",
                Timestamp.from(Instant.now()), id);
    }

    private record Change(UUID id, UUID farmId, UUID planId, Instant effectiveAt, Instant expiresAt, String status) { }

    private record DueChange(UUID id, UUID farmId, Instant effectiveAt) { }

    private record Active(UUID id, UUID planId, Instant startedAt, Instant expiresAt) { }
}
