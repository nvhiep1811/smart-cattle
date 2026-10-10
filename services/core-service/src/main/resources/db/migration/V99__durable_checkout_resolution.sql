-- Resolution of an unpaid checkout is historical evidence, not its latest
-- provider observation. A later paid/partial observation must remain writable
-- for recovery even if a replacement checkout already exists.
ALTER TABLE subscription_orders ADD COLUMN checkout_resolved_at TIMESTAMPTZ;
UPDATE subscription_orders
SET checkout_resolved_at=COALESCE(reconciliation_checked_at,CURRENT_TIMESTAMP)
WHERE provider_observation->>'status' IN ('CANCELLED','EXPIRED','FAILED')
  AND provider_observation->'amountPaid'='0'::jsonb
  AND provider_observation->'amountRemaining'=provider_observation->'amount';

DROP INDEX uq_subscription_order_unresolved;
CREATE UNIQUE INDEX uq_subscription_order_unresolved ON subscription_orders(farm_id)
    WHERE status IN ('PREPARED','CREATING','RECONCILIATION_REQUIRED')
      AND settlement_applied_at IS NULL
      AND checkout_resolved_at IS NULL;
