package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.repository.PaymentSettlementRepository.PendingSettlement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Applies a verified payment to the farm entitlement exactly once. */
@Service
@RequiredArgsConstructor
public class SubscriptionEntitlementService {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private final JdbcTemplate jdbc;

    @Transactional
    public void apply(PendingSettlement settlement) {
        if (settlement.paidAmount() != settlement.expectedAmount() || !"VND".equals(settlement.currency())) {
            throw new AppException(ErrorCode.CONFLICT, "Verified payment does not match the order");
        }
        jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, settlement.farmId());
        Active active = jdbc.query("""
                SELECT s.id,s.service_plan_id,s.started_at,s.expires_at,p.is_default
                FROM farm_subscriptions s
                JOIN service_plans p ON p.id=s.service_plan_id
                WHERE s.farm_id=? AND s.status='ACTIVE'
                FOR UPDATE
                """,
                (rs, row) -> new Active(rs.getObject("id", UUID.class), rs.getObject("service_plan_id", UUID.class),
                        rs.getTimestamp("started_at").toInstant(),
                        rs.getTimestamp("expires_at") == null ? null : rs.getTimestamp("expires_at").toInstant(),
                        rs.getBoolean("is_default")),
                settlement.farmId()).stream().findFirst().orElse(null);

        int months = settlement.offer().billingPeriodMonths() == null ? 0 : settlement.offer().billingPeriodMonths();
        if (months < 1 || settlement.offer().price() == null || settlement.offer().price().signum() <= 0) {
            throw new AppException(ErrorCode.CONFLICT, "The paid offer is no longer applicable");
        }
        Instant now = Instant.now();
        switch (settlement.operation()) {
            case PURCHASE -> purchase(settlement, active, months, now);
            case RENEW -> renew(settlement, active, months, now);
            case CHANGE -> scheduleChange(settlement, active, months, now);
        }
    }

    private void purchase(PendingSettlement settlement, Active active, int months, Instant now) {
        if (active != null && !active.defaultPlan())
            throw conflict("The farm already has a paid subscription");
        if (active != null)
            expire(active, now);
        insertActive(settlement.farmId(), settlement.planId(), now, plusMonths(now, months));
    }

    private void renew(PendingSettlement settlement, Active active, int months, Instant now) {
        if (active == null || !settlement.planId().equals(active.planId()) || active.expiresAt() == null
                || !active.expiresAt().isAfter(now))
            throw conflict("The renewal basis is no longer active");
        Instant renewedExpiry = plusMonths(active.expiresAt(), months);
        jdbc.update("UPDATE farm_subscriptions SET expires_at=? WHERE id=? AND status='ACTIVE'",
                Timestamp.from(renewedExpiry), active.id());

        Duration extension = Duration.between(active.expiresAt(), renewedExpiry);
        List<ScheduledChange> scheduledChanges = jdbc.query("""
                        SELECT id,effective_at,expires_at FROM farm_subscription_changes
                        WHERE farm_id=? AND status='SCHEDULED' FOR UPDATE
                        """,
                (rs, row) -> new ScheduledChange(rs.getObject("id", UUID.class),
                        rs.getTimestamp("effective_at").toInstant(), rs.getTimestamp("expires_at").toInstant()),
                settlement.farmId());
        for (ScheduledChange change : scheduledChanges) {
            jdbc.update("UPDATE farm_subscription_changes SET effective_at=?,expires_at=? WHERE id=? AND status='SCHEDULED'",
                    Timestamp.from(change.effectiveAt().plus(extension)),
                    Timestamp.from(change.expiresAt().plus(extension)), change.id());
        }
    }

    private void scheduleChange(PendingSettlement settlement, Active active, int months, Instant now) {
        if (active == null || active.defaultPlan() || active.expiresAt() == null || !active.expiresAt().isAfter(now)
                || settlement.planId().equals(active.planId()))
            throw conflict("The plan change basis is no longer active");
        Instant effectiveAt = active.expiresAt();
        jdbc.update(
                """
                        INSERT INTO farm_subscription_changes(id,farm_id,source_order_id,service_plan_id,effective_at,expires_at,status,created_at)
                        VALUES (?,?,?,?,?,?,'SCHEDULED',?)
                        ON CONFLICT (source_order_id) DO NOTHING
                        """,
                UUID.randomUUID(), settlement.farmId(), settlement.orderId(), settlement.planId(),
                Timestamp.from(effectiveAt), Timestamp.from(plusMonths(effectiveAt, months)),
                Timestamp.from(now));
    }

    private void expire(Active active, Instant now) {
        Instant expiresAt = now.isAfter(active.startedAt()) ? now : active.startedAt().plusNanos(1);
        jdbc.update("UPDATE farm_subscriptions SET status='EXPIRED',expires_at=? WHERE id=? AND status='ACTIVE'",
                Timestamp.from(expiresAt), active.id());
    }

    private void insertActive(UUID farmId, UUID planId, Instant startedAt, Instant expiresAt) {
        jdbc.update("""
                INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at,expires_at,auto_renew)
                VALUES (?,?,?,'ACTIVE',?,?,FALSE)
                """, UUID.randomUUID(), farmId, planId, Timestamp.from(startedAt), Timestamp.from(expiresAt));
    }

    private Instant plusMonths(Instant value, int months) {
        ZonedDateTime local = value.atZone(BUSINESS_ZONE).plusMonths(months);
        return local.toInstant();
    }

    private AppException conflict(String message) {
        return new AppException(ErrorCode.CONFLICT, message);
    }

    private record Active(UUID id, UUID planId, Instant startedAt, Instant expiresAt, boolean defaultPlan) {
    }

    private record ScheduledChange(UUID id, Instant effectiveAt, Instant expiresAt) {
    }
}
