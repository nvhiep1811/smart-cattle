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
        Instant effectiveAt = jdbc.queryForObject("""
                SELECT t.effective_at FROM owner_plan_terms t
                JOIN subscription_orders o ON o.id=t.source_order_id AND o.owner_user_id=t.owner_user_id
                WHERE o.id=? AND o.farm_id=?
                """, Timestamp.class, order, farm).toInstant();
        return new ReceiptDelivery(recipient, appliedAt, effectiveAt);
    }
}
