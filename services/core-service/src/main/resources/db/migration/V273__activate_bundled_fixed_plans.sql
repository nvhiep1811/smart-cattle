-- Convert the bundled active catalog as a unit. Do not publish disabled plans,
-- overwrite administrator-configured fixed prices, or alter existing contracts.
WITH bundled(code, tier, monthly, yearly, vision, agent, capabilities) AS (
    VALUES
        ('OWNER_BASIC',         0,      0,       0,   20,  10, '["AI_AGENT","AI_VISION"]'::jsonb),
        ('OWNER_STANDARD',      1, 199000, 1990000,  200,  50, '["AI_AGENT","AI_VISION","FCR_REPORT","LOT_PROFIT"]'::jsonb),
        ('OWNER_PROFESSIONAL',  2, 399000, 3990000, 1000, 200, '["AI_AGENT","AI_VISION","FCR_REPORT","LOT_PROFIT","SUPPORT_PRIORITY"]'::jsonb)
), eligible AS (
    SELECT p.id, b.* FROM service_plans p JOIN bundled b USING (code)
    WHERE p.status='ACTIVE' AND p.currency='VND' AND p.pricing_model='LEGACY_FORMULA'
      AND p.is_default=(b.tier=0)
      AND ((b.tier=0 AND p.price=0 AND p.fixed_policy_revision=1)
        OR (b.tier>0 AND p.price>0 AND p.fixed_policy_revision=0
            AND NOT EXISTS (SELECT 1 FROM service_plan_period_prices pp WHERE pp.service_plan_id=p.id)))
), switched AS (
    UPDATE service_plans p
    SET pricing_model='FIXED_PERIOD', tier_rank=e.tier,
        name=CASE WHEN e.tier=0 THEN 'Miễn phí' ELSE p.name END,
        price=e.monthly, billing_period_months=CASE WHEN e.tier>0 THEN 1 END,
        fixed_policy=jsonb_build_object('schemaVersion',4,'capabilities',e.capabilities,
            'limits',jsonb_build_object('aiVisionWindowLimit',e.vision,'aiAgentWindowLimit',e.agent,'aiWindowHours',5)),
        fixed_policy_revision=p.fixed_policy_revision+1, version=p.version+1
    FROM eligible e WHERE p.id=e.id AND (SELECT count(*) FROM eligible)=3
    RETURNING p.id, e.tier, e.monthly, e.yearly
)
INSERT INTO service_plan_period_prices(id,service_plan_id,billing_period_months,price_vnd,status,price_revision)
SELECT gen_random_uuid(),s.id,v.months,v.amount,'ACTIVE',1
FROM switched s CROSS JOIN LATERAL (VALUES (1,s.monthly),(12,s.yearly)) v(months,amount)
WHERE s.tier>0;

-- Opt-in transitions only. Keep the original entitlement and the instant it was
-- replaced without splitting a paid period or changing its settlement basis.
CREATE TABLE owner_plan_term_policy_transitions (
    term_id UUID PRIMARY KEY REFERENCES owner_plan_terms(id),
    previous_herd_size INTEGER NOT NULL CHECK (previous_herd_size>0),
    previous_policy_snapshot JSONB NOT NULL CHECK (previous_policy_snapshot @> '{"schemaVersion":3}'::jsonb),
    previous_policy_revision BIGINT NOT NULL CHECK (previous_policy_revision>0),
    transitioned_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
