-- Preserve V141 already applied by shared test fixtures; keep this lookup change additive.
CREATE INDEX idx_subscription_payment_event_bound_order ON subscription_payment_events(subscription_order_id)
    WHERE subscription_order_id IS NOT NULL;
