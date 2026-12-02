package com.smartcattle.core_service.domain.subscription.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Typed committed-state projections for transactional subscription email publishers. */
@Repository
@RequiredArgsConstructor
public class SubscriptionEmailRepository {
    private final JdbcTemplate jdbc;

    public record ReceiptDelivery(String recipient, Instant appliedAt, Instant effectiveAt) { }

    public ReceiptDelivery receipt(UUID farm, UUID order, UUID settlement) {
        String recipient = jdbc.queryForObject("""
                SELECT u.email FROM subscription_orders o JOIN users u ON u.id=o.actor_id
                WHERE o.id=? AND o.farm_id=?
                """, String.class, order, farm);
        Instant appliedAt = jdbc.queryForObject("""
                SELECT applied_at FROM subscription_payment_settlements
                WHERE id=? AND subscription_order_id=? AND farm_id=? AND status='APPLIED'
                """, Timestamp.class, settlement, order, farm).toInstant();
        Timestamp scheduled = jdbc.query("""
                SELECT effective_at FROM farm_subscription_changes
                WHERE source_order_id=? AND farm_id=? AND status='SCHEDULED'
                ORDER BY effective_at LIMIT 1
                """, (row, index) -> row.getTimestamp(1), order, farm).stream().findFirst().orElse(null);
        return new ReceiptDelivery(recipient, appliedAt, scheduled == null ? appliedAt : scheduled.toInstant());
    }

    public String verifiedOwner(UUID farm) {
        return jdbc.query("""
                SELECT u.email FROM farm_memberships m JOIN users u ON u.id=m.user_id
                WHERE m.farm_id=? AND m.farm_role='FARM_OWNER' AND m.status='ACTIVE'
                  AND u.enabled=true AND u.email_verified=true
                ORDER BY m.created_at,m.id LIMIT 1
                """, (row, index) -> row.getString(1), farm).stream().findFirst().orElse(null);
    }

    public String cancellationPlan(UUID farm, UUID cancellation) {
        return jdbc.queryForObject("""
                SELECT p.name FROM farm_subscription_cancellations c
                JOIN farm_subscriptions s ON s.id=c.subscription_id AND s.farm_id=c.farm_id
                JOIN service_plans p ON p.id=s.service_plan_id WHERE c.id=? AND c.farm_id=?
                """, String.class, cancellation, farm);
    }

    public String planName(UUID plan) {
        return jdbc.queryForObject("SELECT name FROM service_plans WHERE id=?", String.class, plan);
    }

    public record PlanOffer(String name, java.math.BigDecimal price, Integer billingPeriodMonths, String status) { }

    public PlanOffer planOffer(UUID plan) {
        return jdbc.query("""
                SELECT name, price, billing_period_months, status FROM service_plans WHERE id=?
                """, (rs, row) -> new PlanOffer(rs.getString("name"), rs.getBigDecimal("price"),
                rs.getObject("billing_period_months", Integer.class), rs.getString("status")), plan)
                .stream().findFirst().orElse(null);
    }
}
