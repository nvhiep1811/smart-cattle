-- A dispatched order remains PENDING as provider evidence after settlement.
-- Farm-locked application logic checks pending settlements separately, so the
-- database uniqueness guard must not permanently block a later order.
DROP INDEX uq_subscription_order_unresolved;
CREATE UNIQUE INDEX uq_subscription_order_unresolved ON subscription_orders(farm_id)
    WHERE status IN ('PREPARED','CREATING','RECONCILIATION_REQUIRED');
