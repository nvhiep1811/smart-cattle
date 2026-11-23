-- Additive retry ordering: a failed application goes behind untouched/older-due
-- settlements instead of monopolizing the worker's bounded first 50 rows.
-- Existing evidence and retryable state are preserved; no paid event is discarded.
ALTER TABLE subscription_payment_settlements ADD COLUMN last_attempt_at TIMESTAMPTZ;

CREATE INDEX idx_subscription_payment_settlements_retry_order
    ON subscription_payment_settlements ((COALESCE(last_attempt_at,created_at)),id)
    WHERE status IN ('VERIFIED_PENDING_APPLY','RETRYABLE');
