package com.smartcattle.core_service.domain.subscription.service;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
@Slf4j
public class SubscriptionExpiryReminderService {
    private static final int BATCH_SIZE = 50;
    private final JdbcTemplate jdbc;
    private final PlatformTransactionManager transactions;
    private final SubscriptionLifecycleEmailPublisher emails;

    @Scheduled(fixedDelayString = "${app.subscription.email-reminders.scan-delay:PT30M}")
    public void scan() {
        scanAt(Instant.now());
    }

    public void scanAt(Instant now) {
        Instant horizon = now.plus(7, ChronoUnit.DAYS);
        Candidate cursor = null;
        TransactionTemplate transaction = new TransactionTemplate(transactions);
        while (true) {
            List<Candidate> batch = due(horizon, now, cursor);
            if (batch.isEmpty()) return;
            for (Candidate candidate : batch) {
                try {
                    transaction.executeWithoutResult(status -> evaluate(candidate, now));
                } catch (RuntimeException failure) {
                    log.warn("Subscription reminder {} will be retried: {}", candidate.id(),
                            failure.getClass().getSimpleName());
                }
            }
            if (batch.size() < BATCH_SIZE) return;
            cursor = batch.getLast();
        }
    }

    private List<Candidate> due(Instant horizon, Instant now, Candidate cursor) {
        String sql = """
                SELECT s.id,s.farm_id,s.expires_at FROM farm_subscriptions s
                JOIN service_plans p ON p.id=s.service_plan_id
                WHERE s.status='ACTIVE' AND p.is_default=false AND s.expires_at>? AND s.expires_at<=?
                """ + (cursor == null ? "" : " AND (s.expires_at,s.id)>(?,?) ")
                + " ORDER BY s.expires_at,s.id LIMIT ?";
        Object[] args = cursor == null
                ? new Object[]{Timestamp.from(now), Timestamp.from(horizon), BATCH_SIZE}
                : new Object[]{Timestamp.from(now), Timestamp.from(horizon),
                        Timestamp.from(cursor.expiryAt()), cursor.id(), BATCH_SIZE};
        return jdbc.query(sql, (rs, row) -> new Candidate(rs.getObject("id", UUID.class),
                rs.getObject("farm_id", UUID.class), rs.getTimestamp("expires_at").toInstant()), args);
    }

    private void evaluate(Candidate candidate, Instant now) {
        jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, candidate.farmId());
        Active active = jdbc.query("""
                SELECT s.id,s.service_plan_id,s.expires_at,p.is_default
                FROM farm_subscriptions s JOIN service_plans p ON p.id=s.service_plan_id
                WHERE s.id=? AND s.farm_id=? AND s.status='ACTIVE' FOR UPDATE OF s
                """, (rs, row) -> new Active(rs.getObject("id", UUID.class),
                rs.getObject("service_plan_id", UUID.class), rs.getTimestamp("expires_at").toInstant(),
                rs.getBoolean("is_default")), candidate.id(), candidate.farmId())
                .stream().findFirst().orElse(null);
        if (active == null || active.defaultPlan() || !active.expiryAt().equals(candidate.expiryAt())
                || !active.expiryAt().isAfter(now)) return;
        boolean futurePaidRights = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM farm_subscription_changes
                  WHERE farm_id=? AND status IN ('SCHEDULED','RETRYABLE') AND expires_at>?)
                """, Boolean.class, candidate.farmId(), Timestamp.from(active.expiryAt())));
        if (futurePaidRights) return;
        boolean cancellationPending = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM farm_subscription_cancellations
                  WHERE farm_id=? AND subscription_id=? AND status='SCHEDULED')
                """, Boolean.class, candidate.farmId(), active.id()));
        Instant oneDayBefore = active.expiryAt().minus(1, ChronoUnit.DAYS);
        int days = now.isBefore(oneDayBefore) ? 7 : 1;
        emails.expiryReminder(candidate.farmId(), active.id(), active.planId(), active.expiryAt(),
                days, cancellationPending);
    }

    private record Candidate(UUID id, UUID farmId, Instant expiryAt) { }
    private record Active(UUID id, UUID planId, Instant expiryAt, boolean defaultPlan) { }
}
