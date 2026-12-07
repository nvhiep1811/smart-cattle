-- Snapshot the contracted plan price and billing period on farm_subscriptions so Platform MRR
-- reflects what active farms actually paid rather than jumping retroactively on catalog repricing.
ALTER TABLE farm_subscriptions
    ADD COLUMN contracted_price_vnd NUMERIC(14, 2),
    ADD COLUMN contracted_billing_period_months INTEGER;

-- Backfill existing subscriptions from the latest applied order's offer snapshot for that farm & plan.
UPDATE farm_subscriptions s
SET contracted_price_vnd = (o.offer ->> 'price')::numeric(14, 2),
    contracted_billing_period_months = GREATEST(COALESCE((o.offer ->> 'billingPeriodMonths')::int, 1), 1)
FROM (
    SELECT DISTINCT ON (farm_id, plan_id)
        farm_id,
        plan_id,
        offer
    FROM subscription_orders
    WHERE settlement_applied_at IS NOT NULL
      AND offer IS NOT NULL
      AND offer ? 'price'
    ORDER BY farm_id, plan_id, settlement_applied_at DESC, created_at DESC
) o
WHERE s.farm_id = o.farm_id
  AND s.service_plan_id = o.plan_id
  AND s.contracted_price_vnd IS NULL;
