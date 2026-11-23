-- Add typed policy storage without reinterpreting historical marketing metadata.
-- JSON snapshot columns hold the policy document; plan/revision are separate immutable bindings.
CREATE FUNCTION subscription_entitlement_policy_valid(policy JSONB)
RETURNS BOOLEAN LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE
    capability JSONB;
    quota JSONB;
BEGIN
    IF policy IS NULL OR jsonb_typeof(policy) IS DISTINCT FROM 'object' THEN
        RETURN FALSE;
    END IF;
    IF NOT (policy ?& ARRAY['schemaVersion','capabilities','limits'])
        OR (SELECT count(*) FROM jsonb_object_keys(policy)) <> 3
        OR jsonb_typeof(policy->'schemaVersion') IS DISTINCT FROM 'number'
        OR (policy->'schemaVersion')::TEXT <> '1'
        OR jsonb_typeof(policy->'capabilities') IS DISTINCT FROM 'array'
        OR jsonb_typeof(policy->'limits') IS DISTINCT FROM 'object' THEN
        RETURN FALSE;
    END IF;
    IF NOT ((policy->'limits') ?& ARRAY['activeCattle','workerSeats'])
        OR (SELECT count(*) FROM jsonb_object_keys(policy->'limits')) <> 2 THEN
        RETURN FALSE;
    END IF;
    FOR capability IN SELECT value FROM jsonb_array_elements(policy->'capabilities') LOOP
        IF jsonb_typeof(capability) IS DISTINCT FROM 'string'
            OR capability NOT IN ('"AI_AGENT"'::JSONB, '"AI_VISION"'::JSONB) THEN
            RETURN FALSE;
        END IF;
    END LOOP;
    IF (SELECT count(*) FROM jsonb_array_elements(policy->'capabilities'))
        <> (SELECT count(DISTINCT value) FROM jsonb_array_elements(policy->'capabilities')) THEN
        RETURN FALSE;
    END IF;
    FOR quota IN SELECT value FROM jsonb_each(policy->'limits') LOOP
        IF jsonb_typeof(quota) = 'null' THEN
            CONTINUE;
        END IF;
        IF jsonb_typeof(quota) IS DISTINCT FROM 'number' OR quota::TEXT !~ '^(0|[1-9][0-9]*)$' THEN
            RETURN FALSE;
        END IF;
        IF quota::TEXT::NUMERIC > 9223372036854775807 THEN
            RETURN FALSE;
        END IF;
    END LOOP;
    RETURN TRUE;
END;
$$;

ALTER TABLE service_plans
    ADD COLUMN entitlement_policy JSONB,
    ADD COLUMN entitlement_policy_revision BIGINT NOT NULL DEFAULT 0,
    ADD CONSTRAINT ck_service_plan_entitlement_policy CHECK (
        (entitlement_policy IS NULL AND entitlement_policy_revision = 0)
        OR (entitlement_policy IS NOT NULL AND entitlement_policy_revision > 0
            AND subscription_entitlement_policy_valid(entitlement_policy))
    );

ALTER TABLE subscription_orders
    ADD COLUMN entitlement_policy_snapshot JSONB,
    ADD COLUMN entitlement_policy_revision BIGINT,
    ADD COLUMN entitlement_policy_origin VARCHAR(20) NOT NULL DEFAULT 'UNCONFIGURED',
    ADD CONSTRAINT ck_order_entitlement_policy CHECK (
        (entitlement_policy_origin = 'EXPLICIT' AND entitlement_policy_snapshot IS NOT NULL
            AND entitlement_policy_revision IS NOT NULL AND entitlement_policy_revision > 0
            AND subscription_entitlement_policy_valid(entitlement_policy_snapshot))
        OR (entitlement_policy_origin IN ('UNCONFIGURED','LEGACY_COMPAT')
            AND entitlement_policy_snapshot IS NULL AND entitlement_policy_revision IS NULL)
    ),
    ADD CONSTRAINT uq_order_entitlement_binding UNIQUE (farm_id,id,plan_id);

ALTER TABLE farm_subscriptions
    ADD CONSTRAINT uq_subscription_entitlement_binding UNIQUE (farm_id,id,service_plan_id);

CREATE TABLE farm_entitlement_terms (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    service_plan_id UUID NOT NULL REFERENCES service_plans(id),
    subscription_id UUID,
    source_order_id UUID UNIQUE,
    effective_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    policy_snapshot JSONB,
    policy_revision BIGINT,
    policy_origin VARCHAR(20) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_entitlement_subscription_binding
        FOREIGN KEY (farm_id,subscription_id,service_plan_id)
        REFERENCES farm_subscriptions(farm_id,id,service_plan_id),
    CONSTRAINT fk_entitlement_order_binding
        FOREIGN KEY (farm_id,source_order_id,service_plan_id)
        REFERENCES subscription_orders(farm_id,id,plan_id),
    CONSTRAINT ck_entitlement_interval CHECK (expires_at > effective_at),
    CONSTRAINT ck_entitlement_term_policy CHECK (
        (policy_origin = 'EXPLICIT' AND policy_snapshot IS NOT NULL AND policy_revision IS NOT NULL
            AND policy_revision > 0 AND subscription_entitlement_policy_valid(policy_snapshot))
        OR (policy_origin = 'LEGACY_COMPAT' AND policy_snapshot IS NULL AND policy_revision IS NULL)
    )
);
CREATE INDEX idx_entitlement_farm_time ON farm_entitlement_terms(farm_id,effective_at,expires_at,id);
CREATE INDEX idx_entitlement_subscription ON farm_entitlement_terms(subscription_id)
    WHERE subscription_id IS NOT NULL;

-- Farm row serialization enforces nonoverlap in application transactions; no extension dependency.
CREATE TABLE subscription_entitlement_rollout (
    id SMALLINT PRIMARY KEY CHECK (id = 1),
    migration_cutoff TIMESTAMPTZ NOT NULL,
    legacy_reviewed BOOLEAN NOT NULL DEFAULT FALSE
);
INSERT INTO subscription_entitlement_rollout(id,migration_cutoff,legacy_reviewed)
    VALUES (1,CURRENT_TIMESTAMP,FALSE);
