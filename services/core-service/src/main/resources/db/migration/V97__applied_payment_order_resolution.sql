-- Payment and dispatch are independent. Applied payments must release the
-- farm's purchase lock even when the create-link response was lost. Preserve
-- dispatch identity/status so late completion and provider reconciliation replay.
ALTER TABLE subscription_orders ADD COLUMN settlement_applied_at TIMESTAMPTZ;

UPDATE subscription_orders o
-- For legacy APPLIED evidence without an application time, migration time is
-- only a lock-release marker; payment revenue continues to use the settlement.
SET settlement_applied_at=COALESCE(s.applied_at,CURRENT_TIMESTAMP)
FROM subscription_payment_settlements s
WHERE s.subscription_order_id=o.id AND s.status='APPLIED';

DROP INDEX uq_subscription_order_unresolved;
CREATE UNIQUE INDEX uq_subscription_order_unresolved ON subscription_orders(farm_id)
    WHERE status IN ('PREPARED','CREATING','RECONCILIATION_REQUIRED')
      AND settlement_applied_at IS NULL;
