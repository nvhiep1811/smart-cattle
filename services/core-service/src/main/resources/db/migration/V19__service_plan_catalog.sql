-- Preserve legacy offers until their billing metadata is explicitly configured.
ALTER TABLE service_plans
    ADD COLUMN currency VARCHAR(3),
    ADD COLUMN billing_period_months INTEGER,
    ADD COLUMN features JSONB NOT NULL DEFAULT '[]'::jsonb,
    ADD COLUMN limits JSONB NOT NULL DEFAULT '{}'::jsonb,
    ADD CONSTRAINT ck_plan_currency CHECK (currency IS NULL OR currency = 'VND'),
    ADD CONSTRAINT ck_plan_period CHECK (billing_period_months IS NULL OR billing_period_months > 0),
    ADD CONSTRAINT ck_plan_features CHECK (jsonb_typeof(features) = 'array'),
    ADD CONSTRAINT ck_plan_limits CHECK (jsonb_typeof(limits) = 'object');

-- Only the existing free default has known non-recurring billing semantics.
UPDATE service_plans SET currency = 'VND' WHERE is_default AND price = 0;
