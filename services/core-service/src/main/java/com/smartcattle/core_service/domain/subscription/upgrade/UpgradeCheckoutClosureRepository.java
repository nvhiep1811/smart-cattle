package com.smartcattle.core_service.domain.subscription.upgrade;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Uses stored trusted observations, not a browser's cancellation or a local expiry timer. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class UpgradeCheckoutClosureRepository {
    private final JdbcTemplate jdbc;

    record Closure(UUID quoteId, UUID farmId, UUID orderId, String fingerprint, String channel, long orderCode,
                   UUID dispatchToken, String status, long amount, String linkId, Instant observedAt, String observation) { }

    Optional<Closure> lock(UUID farm, UUID order) {
        // Ordinary orders do not depend on the new upgrade tables or their fixture schema.
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM subscription_orders WHERE farm_id=? AND id=? AND operation='UPGRADE')",
                Boolean.class, farm, order))) return Optional.empty();
        jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farm);
        return jdbc.query("""
                SELECT q.id AS quote_id,q.farm_id,o.id AS order_id,q.request_fingerprint,o.provider_channel,
                       o.provider_order_code,o.dispatch_token,o.provider_observation->>'status' AS provider_status,
                       o.payable_vnd,o.provider_observation->>'paymentLinkId' AS link_id,
                       o.reconciliation_checked_at,o.provider_observation::text AS observation
                FROM subscription_upgrade_quotes q
                JOIN subscription_orders o ON o.id=q.checkout_order_id AND o.farm_id=q.farm_id AND o.upgrade_quote_id=q.id
                WHERE q.farm_id=? AND o.id=? AND q.status='CHECKOUT' AND o.operation='UPGRADE'
                  AND o.status IN ('CREATING','PENDING','RECONCILIATION_REQUIRED') AND o.settlement_applied_at IS NULL
                  AND o.provider_channel IS NOT NULL AND o.provider_order_code IS NOT NULL
                  AND o.dispatch_token IS NOT NULL AND o.dispatched_at IS NOT NULL AND o.checkout_resolved_at IS NOT NULL
                  AND o.reconciliation_checked_at IS NOT NULL AND o.payable_vnd>0
                  AND o.provider_request->'orderCode'=to_jsonb(o.provider_order_code)
                  AND o.provider_request->'amount'=to_jsonb(o.payable_vnd)
                  AND o.provider_observation->'orderCode'=to_jsonb(o.provider_order_code)
                  AND o.provider_observation->'amount'=to_jsonb(o.payable_vnd)
                  AND o.provider_observation->>'status' IN ('CANCELLED','EXPIRED','FAILED')
                  AND o.provider_observation->'amountPaid'='0'::jsonb
                  AND o.provider_observation->'amountRemaining'=to_jsonb(o.payable_vnd)
                  AND length(o.provider_observation->>'paymentLinkId') BETWEEN 1 AND 128
                  AND length(o.provider_observation::text)<=65536
                  AND (o.provider_link IS NULL OR o.provider_link->>'paymentLinkId'=o.provider_observation->>'paymentLinkId')
                  AND NOT EXISTS (SELECT 1 FROM subscription_payment_events e WHERE e.subscription_order_id=o.id)
                  AND NOT EXISTS (SELECT 1 FROM subscription_payment_settlements s WHERE s.subscription_order_id=o.id)
                  AND NOT EXISTS (SELECT 1 FROM subscription_upgrade_applications a WHERE a.quote_id=q.id)
                FOR UPDATE OF q,o
                """, (row,n) -> new Closure(row.getObject("quote_id",UUID.class),row.getObject("farm_id",UUID.class),
                        row.getObject("order_id",UUID.class),row.getString("request_fingerprint"),row.getString("provider_channel"),
                        row.getLong("provider_order_code"),row.getObject("dispatch_token",UUID.class),row.getString("provider_status"),
                        row.getLong("payable_vnd"),row.getString("link_id"),row.getTimestamp("reconciliation_checked_at").toInstant(),
                        row.getString("observation")), farm, order).stream().findFirst();
    }

    boolean record(Closure value) {
        // READ COMMITTED must see evidence committed while lock() waited on an order FK writer.
        return jdbc.update("""
                INSERT INTO subscription_upgrade_checkout_closures(quote_id,farm_id,order_id,provider_channel,
                    provider_order_code,dispatch_token,provider_status,expected_amount,payment_link_id,observed_at,provider_observation)
                SELECT ?,?,?,?,?,?,?,?,?,?,?::jsonb
                WHERE NOT EXISTS (SELECT 1 FROM subscription_payment_events e WHERE e.subscription_order_id=?)
                  AND NOT EXISTS (SELECT 1 FROM subscription_payment_settlements s WHERE s.subscription_order_id=?)
                  AND NOT EXISTS (SELECT 1 FROM subscription_upgrade_applications a WHERE a.quote_id=?)
                """,value.quoteId(),value.farmId(),value.orderId(),value.channel(),value.orderCode(),value.dispatchToken(),
                value.status(),value.amount(),value.linkId(),Timestamp.from(value.observedAt()),value.observation(),
                value.orderId(),value.orderId(),value.quoteId())==1;
    }

    void close(Closure value) {
        if (jdbc.update("""
                UPDATE subscription_upgrade_quotes SET status='CANCELLED'
                WHERE id=? AND farm_id=? AND checkout_order_id=? AND status='CHECKOUT'
                """,value.quoteId(),value.farmId(),value.orderId())!=1) {
            throw new IllegalStateException("Unpaid upgrade closure lost its quote binding");
        }
    }
}
