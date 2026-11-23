-- Authenticated, validated provider evidence can resolve an unpaid checkout;
-- elapsed local TTL alone cannot. Keep its identity for late payment/replay.
-- Pending verified settlements remain protected by the farm-locked service guard.
DROP INDEX uq_subscription_order_unresolved;
CREATE UNIQUE INDEX uq_subscription_order_unresolved ON subscription_orders(farm_id)
    WHERE status IN ('PREPARED','CREATING','RECONCILIATION_REQUIRED')
      AND settlement_applied_at IS NULL
      AND NOT COALESCE(
          provider_observation->>'status' IN ('CANCELLED','EXPIRED','FAILED')
          AND provider_observation->'amountPaid'='0'::jsonb
          AND provider_observation->'amountRemaining'=provider_observation->'amount', false);
