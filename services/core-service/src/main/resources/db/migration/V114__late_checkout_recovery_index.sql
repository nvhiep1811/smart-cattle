-- Resolution is historical evidence, not proof against late payment (V99).
-- Match the widened recovery scan without changing/deleting any payment record.
CREATE INDEX idx_payment_reconciliation_outstanding ON subscription_orders(dispatched_at,id)
    WHERE status IN ('CREATING','PENDING','RECONCILIATION_REQUIRED')
      AND dispatch_token IS NOT NULL AND settlement_applied_at IS NULL;
DROP INDEX idx_payment_reconciliation_candidates;
