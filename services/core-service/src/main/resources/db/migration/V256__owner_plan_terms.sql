-- Account coverage is independent of existing farm terms and order settlement.
ALTER TABLE subscription_orders
    ADD COLUMN owner_user_id UUID REFERENCES users(id),
    ADD COLUMN herd_size INT CHECK (herd_size > 0);

CREATE TABLE owner_plan_terms (
    id UUID PRIMARY KEY,
    owner_user_id UUID NOT NULL REFERENCES users(id),
    service_plan_id UUID NOT NULL REFERENCES service_plans(id),
    herd_size INT NOT NULL CHECK (herd_size > 0),
    price_vnd NUMERIC(14,2) NOT NULL CHECK (price_vnd >= 0),
    effective_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ,
    policy_snapshot JSONB NOT NULL CHECK (policy_snapshot @> '{"schemaVersion":3}'::jsonb),
    policy_revision BIGINT NOT NULL CHECK (policy_revision > 0),
    source_order_id UUID UNIQUE REFERENCES subscription_orders(id),
    converted_at TIMESTAMPTZ,
    CONSTRAINT ck_owner_plan_term_interval CHECK (
        isfinite(effective_at)
        AND (expires_at IS NULL OR (isfinite(expires_at) AND expires_at > effective_at))
        AND (converted_at IS NULL OR (isfinite(converted_at) AND converted_at >= effective_at))
    ),
    CONSTRAINT ex_owner_plan_terms_no_overlap EXCLUDE USING gist (
        owner_user_id smartcattle_extensions.gist_uuid_ops WITH =,
        tstzrange(effective_at, LEAST(expires_at, converted_at), '[)') WITH &&
    )
);
