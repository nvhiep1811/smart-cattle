-- P1 & P2 additive schema: fixed monthly/yearly period pricing, versioned v4 window policy,
-- global shared operational caps, and version-branched owner_plan_terms constraints (High 01).
-- Preserves all legacy formula columns, v1-v3 snapshots, owner_free_offer, and existing customer terms.

CREATE FUNCTION subscription_fixed_policy_valid(policy JSONB)
RETURNS BOOLEAN LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE
    capability JSONB;
    quota JSONB;
    window_hours_text TEXT;
    agent_limit_text TEXT;
    vision_limit_text TEXT;
BEGIN
    IF policy IS NULL OR jsonb_typeof(policy) IS DISTINCT FROM 'object' THEN
        RETURN FALSE;
    END IF;
    IF NOT (policy ?& ARRAY['schemaVersion','capabilities','limits'])
        OR (SELECT count(*) FROM jsonb_object_keys(policy)) <> 3
        OR jsonb_typeof(policy->'schemaVersion') IS DISTINCT FROM 'number'
        OR (policy->'schemaVersion')::TEXT <> '4'
        OR jsonb_typeof(policy->'capabilities') IS DISTINCT FROM 'array'
        OR jsonb_typeof(policy->'limits') IS DISTINCT FROM 'object' THEN
        RETURN FALSE;
    END IF;
    IF NOT ((policy->'limits') ?& ARRAY['aiAgentWindowLimit','aiVisionWindowLimit','aiWindowHours'])
        OR (SELECT count(*) FROM jsonb_object_keys(policy->'limits')) <> 3 THEN
        RETURN FALSE;
    END IF;
    FOR capability IN SELECT value FROM jsonb_array_elements(policy->'capabilities') LOOP
        IF jsonb_typeof(capability) IS DISTINCT FROM 'string'
            OR capability NOT IN ('"AI_AGENT"'::JSONB, '"AI_VISION"'::JSONB,
                                  '"FCR_REPORT"'::JSONB, '"LOT_PROFIT"'::JSONB,
                                  '"SUPPORT_PRIORITY"'::JSONB) THEN
            RETURN FALSE;
        END IF;
    END LOOP;
    IF (SELECT count(*) FROM jsonb_array_elements(policy->'capabilities'))
        <> (SELECT count(DISTINCT value) FROM jsonb_array_elements(policy->'capabilities')) THEN
        RETURN FALSE;
    END IF;
    FOR quota IN SELECT value FROM jsonb_each(policy->'limits') LOOP
        IF jsonb_typeof(quota) IS DISTINCT FROM 'number' OR quota::TEXT !~ '^(0|[1-9][0-9]*)$' THEN
            RETURN FALSE;
        END IF;
        IF quota::TEXT::NUMERIC > 9223372036854775807 THEN
            RETURN FALSE;
        END IF;
    END LOOP;
    window_hours_text := (policy->'limits'->'aiWindowHours')::TEXT;
    IF window_hours_text::NUMERIC < 1 OR window_hours_text::NUMERIC > 168 THEN
        RETURN FALSE;
    END IF;
    agent_limit_text := (policy->'limits'->'aiAgentWindowLimit')::TEXT;
    vision_limit_text := (policy->'limits'->'aiVisionWindowLimit')::TEXT;
    IF NOT (policy->'capabilities' @> '["AI_AGENT"]'::JSONB) AND agent_limit_text::NUMERIC <> 0 THEN
        RETURN FALSE;
    END IF;
    IF NOT (policy->'capabilities' @> '["AI_VISION"]'::JSONB) AND vision_limit_text::NUMERIC <> 0 THEN
        RETURN FALSE;
    END IF;
    RETURN TRUE;
END;
$$;

ALTER TABLE service_plans
    ADD COLUMN pricing_model VARCHAR(20) NOT NULL DEFAULT 'LEGACY_FORMULA'
        CHECK (pricing_model IN ('LEGACY_FORMULA','FIXED_PERIOD')),
    ADD COLUMN tier_rank SMALLINT
        CHECK (tier_rank IS NULL OR tier_rank >= 0),
    ADD COLUMN fixed_policy JSONB,
    ADD COLUMN fixed_policy_revision BIGINT NOT NULL DEFAULT 0,
    ADD CONSTRAINT ck_service_plan_fixed_policy CHECK (
        (fixed_policy IS NULL AND fixed_policy_revision = 0)
        OR (fixed_policy IS NOT NULL AND fixed_policy_revision > 0
            AND subscription_fixed_policy_valid(fixed_policy))
    );

CREATE TABLE service_plan_period_prices (
    id UUID PRIMARY KEY,
    service_plan_id UUID NOT NULL REFERENCES service_plans(id),
    billing_period_months SMALLINT NOT NULL CHECK (billing_period_months IN (1, 12)),
    price_vnd BIGINT NOT NULL CHECK (price_vnd >= 0 AND price_vnd <= 999999999999),
    currency VARCHAR(3) NOT NULL DEFAULT 'VND' CHECK (currency = 'VND'),
    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT','ACTIVE','DISABLED')),
    price_revision BIGINT NOT NULL DEFAULT 0 CHECK (price_revision >= 0),
    updated_by UUID REFERENCES users(id),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (service_plan_id, billing_period_months)
);
CREATE INDEX idx_plan_period_prices_active
    ON service_plan_period_prices(service_plan_id, billing_period_months)
    WHERE status = 'ACTIVE';

CREATE TABLE subscription_shared_caps (
    singleton BOOLEAN PRIMARY KEY DEFAULT TRUE CHECK (singleton),
    active_cattle_cap INT NOT NULL CHECK (active_cattle_cap BETWEEN 1 AND 1000000),
    farms_cap INT NOT NULL CHECK (farms_cap BETWEEN 1 AND 10000),
    worker_seats_cap INT NOT NULL CHECK (worker_seats_cap BETWEEN 1 AND 100000),
    ai_window_hours SMALLINT NOT NULL CHECK (ai_window_hours BETWEEN 1 AND 168),
    revision BIGINT NOT NULL DEFAULT 1 CHECK (revision >= 1),
    updated_by UUID REFERENCES users(id),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

INSERT INTO subscription_shared_caps(singleton, active_cattle_cap, farms_cap, worker_seats_cap, ai_window_hours, revision)
VALUES (TRUE, 1000, 10, 100, 5, 1)
ON CONFLICT (singleton) DO NOTHING;

CREATE TABLE subscription_shared_cap_audit_logs (
    id UUID PRIMARY KEY,
    actor_id UUID NOT NULL REFERENCES users(id),
    action VARCHAR(40) NOT NULL CHECK (action IN ('UPDATE_SHARED_CAPS')),
    detail JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- High 01: allow schemaVersion 4 terms without herd_size while strictly requiring herd_size > 0 for schemaVersion 3.
ALTER TABLE owner_plan_terms
    ALTER COLUMN herd_size DROP NOT NULL,
    DROP CONSTRAINT owner_plan_terms_herd_size_check,
    DROP CONSTRAINT owner_plan_terms_policy_snapshot_check,
    ADD CONSTRAINT ck_owner_plan_term_schema_policy CHECK (
        (policy_snapshot @> '{"schemaVersion":3}'::jsonb
            AND herd_size IS NOT NULL AND herd_size > 0)
        OR (policy_snapshot @> '{"schemaVersion":4}'::jsonb
            AND herd_size IS NULL
            AND subscription_fixed_policy_valid(policy_snapshot))
    );

ALTER TABLE service_plan_audit_logs
    DROP CONSTRAINT ck_service_plan_audit_action,
    ADD CONSTRAINT ck_service_plan_audit_action
        CHECK (action IN ('CREATE_DRAFT','UPDATE_DRAFT','CHANGE_STATUS','UPDATE_POLICY','RENAME',
                          'UPDATE_PRICE','UPDATE_FORMULA','UPDATE_FIXED_PRICING','UPDATE_FIXED_POLICY','PUBLISH_FIXED_PLAN'));

-- Populate default Free plan's v4 fixed policy and 0 VND period prices without disturbing legacy formula/prices.
UPDATE service_plans
SET tier_rank = COALESCE(tier_rank, 0),
    fixed_policy = '{"schemaVersion":4,"capabilities":["AI_AGENT","AI_VISION"],"limits":{"aiAgentWindowLimit":10,"aiVisionWindowLimit":20,"aiWindowHours":5}}'::jsonb,
    fixed_policy_revision = 1
WHERE is_default AND currency = 'VND' AND price = 0 AND fixed_policy IS NULL;

INSERT INTO service_plan_period_prices(id, service_plan_id, billing_period_months, price_vnd, currency, status, price_revision)
SELECT gen_random_uuid(), p.id, periods.months, 0, 'VND', 'ACTIVE', 1
FROM service_plans p
CROSS JOIN (VALUES (1::smallint), (12::smallint)) AS periods(months)
WHERE p.is_default AND p.currency = 'VND' AND p.price = 0
ON CONFLICT (service_plan_id, billing_period_months) DO NOTHING;

-- Assign default tier_rank when well-known codes already exist, without modifying their ID, name, price, or status.
UPDATE service_plans SET tier_rank = 1 WHERE code = 'OWNER_STANDARD' AND tier_rank IS NULL;
UPDATE service_plans SET tier_rank = 2 WHERE code = 'OWNER_PROFESSIONAL' AND tier_rank IS NULL;

CREATE VIEW owner_free_fixed_offer AS
SELECT p.id AS plan_id,
       p.fixed_policy_revision AS revision,
       p.fixed_policy AS policy
FROM service_plans p
WHERE p.is_default
  AND p.status = 'ACTIVE'
  AND p.currency = 'VND'
  AND p.price = 0
  AND p.fixed_policy IS NOT NULL
  AND p.fixed_policy_revision > 0
  AND subscription_fixed_policy_valid(p.fixed_policy);
