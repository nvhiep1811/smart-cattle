-- Verified funds remain durable, but unavailable farms must not start a paid entitlement clock.
ALTER TABLE subscription_payment_settlements DROP CONSTRAINT subscription_payment_settlements_status_check;
ALTER TABLE subscription_payment_settlements ADD CONSTRAINT subscription_payment_settlements_status_check
    CHECK (status IN ('VERIFIED_PENDING_APPLY','APPLIED','RETRYABLE','REJECTED','REQUIRES_RECONCILIATION'));
