package com.smartcattle.core_service.domain.subscription.repository;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class OwnerPlanChangeRepository {
    private final JdbcTemplate jdbc;

    public record ScheduledChange(UUID id, UUID planId, String planName, Integer cows, Instant appliesAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer billingPeriodMonths) {
        public ScheduledChange(UUID id, UUID planId, String planName, int cows, Instant appliesAt) {
            this(id, planId, planName, cows, appliesAt, null);
        }
    }
    public record NextTerm(UUID planId, String planName, Integer cows, long priceVnd, Instant startsAt, Instant endsAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer billingPeriodMonths) {
        public NextTerm(UUID planId, String planName, int cows, long priceVnd, Instant startsAt, Instant endsAt) {
            this(planId, planName, cows, priceVnd, startsAt, endsAt, null);
        }
    }
    public record LockedUpgrade(UUID basisId, Instant endsAt, long fullPeriodPriceVnd, int billingPeriodMonths) {
        public long annualPriceVnd() { return fullPeriodPriceVnd; }
    }

    public Optional<ScheduledChange> pending(UUID owner, UUID basis) {
        return jdbc.query("""
                SELECT c.id,c.target_plan_id,p.name,c.herd_size,LEAST(b.expires_at,b.converted_at),
                       c.target_billing_period_months
                FROM owner_plan_scheduled_changes c JOIN owner_plan_terms b ON b.id=c.basis_term_id
                JOIN service_plans p ON p.id=c.target_plan_id
                WHERE b.owner_user_id=? AND b.id=? AND c.cancelled_at IS NULL AND c.consumed_by_order_id IS NULL
                """, (row, index) -> {
                    Integer herdSize = row.getObject(4, Integer.class);
                    Integer period = herdSize == null ? row.getInt(6) : null;
                    return new ScheduledChange(row.getObject(1, UUID.class), row.getObject(2, UUID.class),
                            row.getString(3), herdSize, row.getTimestamp(5).toInstant(), period);
                }, owner, basis)
                .stream().findFirst();
    }

    public Optional<NextTerm> nextPaidRenewal(UUID owner, Instant end) {
        return jdbc.query("""
                SELECT t.service_plan_id,p.name,t.herd_size,t.price_vnd,t.effective_at,LEAST(t.expires_at,t.converted_at),
                       t.billing_period_months
                FROM owner_plan_terms t JOIN service_plans p ON p.id=t.service_plan_id
                JOIN owner_term_renewal_orders r ON r.subscription_order_id=t.source_order_id
                WHERE t.owner_user_id=? AND t.effective_at=? AND t.price_vnd>0 AND t.expires_at IS NOT NULL
                  AND LEAST(t.expires_at,t.converted_at)>t.effective_at
                """, (row, index) -> {
                    Integer herdSize = row.getObject(3, Integer.class);
                    Integer period = herdSize == null ? row.getInt(7) : null;
                    return new NextTerm(row.getObject(1, UUID.class), row.getString(2), herdSize,
                            row.getBigDecimal(4).longValueExact(), row.getTimestamp(5).toInstant(),
                            row.getTimestamp(6).toInstant(), period);
                },
                owner, Timestamp.from(end)).stream().findFirst();
    }

    public void schedule(UUID owner, UUID basis, UUID plan, int cows, Instant now) {
        jdbc.update("""
                INSERT INTO owner_plan_scheduled_changes(id,basis_term_id,target_plan_id,herd_size,target_billing_period_months,created_at)
                SELECT ?,b.id,?,?,12,? FROM owner_plan_terms b WHERE b.id=? AND b.owner_user_id=?
                ON CONFLICT(basis_term_id) WHERE cancelled_at IS NULL AND consumed_by_order_id IS NULL
                DO UPDATE SET target_plan_id=EXCLUDED.target_plan_id,herd_size=EXCLUDED.herd_size,
                              target_billing_period_months=EXCLUDED.target_billing_period_months
                """, UUID.randomUUID(), plan, cows, Timestamp.from(now), basis, owner);
    }

    public void scheduleFixed(UUID owner, UUID basis, UUID plan, int billingPeriodMonths, Instant now) {
        jdbc.update("""
                INSERT INTO owner_plan_scheduled_changes(id,basis_term_id,target_plan_id,herd_size,target_billing_period_months,created_at)
                SELECT ?,b.id,?,NULL,?,? FROM owner_plan_terms b WHERE b.id=? AND b.owner_user_id=?
                ON CONFLICT(basis_term_id) WHERE cancelled_at IS NULL AND consumed_by_order_id IS NULL
                DO UPDATE SET target_plan_id=EXCLUDED.target_plan_id,herd_size=NULL,
                              target_billing_period_months=EXCLUDED.target_billing_period_months
                """, UUID.randomUUID(), plan, billingPeriodMonths, Timestamp.from(now), basis, owner);
    }

    public void cancel(UUID owner, UUID basis, Instant now) {
        jdbc.update("""
                UPDATE owner_plan_scheduled_changes c SET cancelled_at=?
                FROM owner_plan_terms b WHERE b.id=c.basis_term_id AND b.id=? AND b.owner_user_id=?
                  AND c.cancelled_at IS NULL AND c.consumed_by_order_id IS NULL
                """, Timestamp.from(now), basis, owner);
    }

    public void consumeRenewalChoice(UUID farm, UUID owner, UUID order) {
        jdbc.update("""
                UPDATE owner_plan_scheduled_changes c SET consumed_by_order_id=o.id
                FROM owner_term_renewal_orders r, subscription_orders o
                WHERE r.scheduled_change_id=c.id AND r.subscription_order_id=o.id
                  AND o.id=? AND o.farm_id=? AND o.owner_user_id=?
                  AND c.cancelled_at IS NULL AND c.consumed_by_order_id IS NULL
                """, order, farm, owner);
    }

    public void bindUpgrade(UUID farm, UUID owner, UUID order, UUID basis, long annualPrice) {
        bindUpgrade(farm, owner, order, basis, annualPrice, 12);
    }

    public void bindUpgrade(UUID farm, UUID owner, UUID order, UUID basis, long fullPeriodPrice, int billingPeriodMonths) {
        int inserted = jdbc.update("""
                INSERT INTO owner_term_upgrade_orders(subscription_order_id,basis_term_id,annual_price_vnd,full_period_price_vnd,billing_period_months)
                SELECT o.id,b.id,?,?,? FROM subscription_orders o
                JOIN owner_plan_terms b ON b.owner_user_id=o.owner_user_id AND b.id=?
                WHERE o.farm_id=? AND o.owner_user_id=? AND o.id=? AND o.operation='CHANGE'
                  AND b.price_vnd>0 AND COALESCE(b.full_period_price_vnd,b.price_vnd::bigint)<? AND b.expires_at IS NOT NULL
                  AND b.effective_at<=o.created_at AND LEAST(b.expires_at,b.converted_at)=o.basis_expires_at
                """, fullPeriodPrice, fullPeriodPrice, billingPeriodMonths, basis, farm, owner, order, fullPeriodPrice);
        if (inserted != 1) {
            throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, "The owner term for upgrade changed");
        }
    }

    public Optional<LockedUpgrade> lockUpgrade(UUID farm, UUID owner, UUID order, Instant at) {
        return jdbc.query("""
                SELECT b.id,o.basis_expires_at,COALESCE(u.full_period_price_vnd,u.annual_price_vnd),u.billing_period_months
                FROM subscription_orders o JOIN owner_term_upgrade_orders u ON u.subscription_order_id=o.id
                JOIN owner_plan_terms b ON b.id=u.basis_term_id AND b.owner_user_id=o.owner_user_id
                WHERE o.farm_id=? AND o.owner_user_id=? AND o.id=? AND o.operation='CHANGE'
                  AND b.price_vnd>0
                  AND COALESCE(b.full_period_price_vnd,b.price_vnd::bigint)<COALESCE(u.full_period_price_vnd,u.annual_price_vnd)
                  AND b.expires_at IS NOT NULL
                  AND b.effective_at<=o.created_at AND o.created_at<o.basis_expires_at
                  AND LEAST(b.expires_at,b.converted_at)=o.basis_expires_at
                  AND tstzrange(b.effective_at,LEAST(b.expires_at,b.converted_at),'[)') @> ?::timestamptz
                FOR UPDATE OF b
                """, (row, index) -> new LockedUpgrade(row.getObject(1, UUID.class), row.getTimestamp(2).toInstant(),
                        row.getLong(3), row.getInt(4)), farm, owner, order, Timestamp.from(at)).stream().findFirst();
    }

    public void convertToUpgrade(UUID owner, LockedUpgrade basis, Instant at) {
        int updated = jdbc.update("""
                UPDATE owner_plan_terms SET converted_at=?
                WHERE owner_user_id=? AND id=? AND price_vnd>0
                  AND LEAST(expires_at,converted_at)=?
                  AND tstzrange(effective_at,LEAST(expires_at,converted_at),'[)') @> ?::timestamptz
                """, Timestamp.from(at), owner, basis.basisId(), Timestamp.from(basis.endsAt()), Timestamp.from(at));
        if (updated != 1) throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, "The owner term for upgrade changed");
    }
}
