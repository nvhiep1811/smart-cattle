ALTER TABLE subscription_orders
    ADD COLUMN provider_observation JSONB,
    ADD COLUMN reconciliation_checked_at TIMESTAMPTZ;

ALTER TABLE subscription_orders ADD CONSTRAINT subscription_observation_object CHECK (
    provider_observation IS NULL OR jsonb_typeof(provider_observation) = 'object'
);
