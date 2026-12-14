-- SQL CHECK accepts UNKNOWN. Require a period explicitly for v4 without changing historical v1-v3 orders.
ALTER TABLE subscription_orders
    ADD CONSTRAINT ck_order_fixed_period_required CHECK (
        NOT (entitlement_policy_snapshot @> '{"schemaVersion":4}'::jsonb)
        OR (billing_period_months IS NOT NULL AND billing_period_months IN (1, 12))
    );
