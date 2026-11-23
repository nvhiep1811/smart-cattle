-- Lazy, validated capture only; migration does not infer paid value for historical terms.
ALTER TABLE farm_entitlement_terms ADD CONSTRAINT uq_monetary_term_binding
    UNIQUE(id,farm_id,source_order_id,service_plan_id);
ALTER TABLE subscription_payment_settlements ADD CONSTRAINT uq_monetary_settlement_binding
    UNIQUE(id,subscription_order_id,farm_id);

CREATE TABLE subscription_monetary_segments (
    term_id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    source_order_id UUID NOT NULL,
    source_settlement_id UUID NOT NULL,
    service_plan_id UUID NOT NULL,
    recognized_vnd BIGINT NOT NULL CHECK (recognized_vnd>=0),
    currency VARCHAR(3) NOT NULL CHECK (currency='VND'),
    billing_period_months INTEGER NOT NULL CHECK (billing_period_months>0),
    policy_revision BIGINT NOT NULL CHECK (policy_revision>0),
    policy_snapshot JSONB NOT NULL CHECK (subscription_entitlement_policy_valid(policy_snapshot)),
    captured_effective_at TIMESTAMPTZ NOT NULL,
    captured_expires_at TIMESTAMPTZ NOT NULL CHECK (captured_expires_at>captured_effective_at),
    captured_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY(term_id,farm_id,source_order_id,service_plan_id)
        REFERENCES farm_entitlement_terms(id,farm_id,source_order_id,service_plan_id),
    FOREIGN KEY(source_settlement_id,source_order_id,farm_id)
        REFERENCES subscription_payment_settlements(id,subscription_order_id,farm_id)
);
CREATE INDEX idx_monetary_segments_farm ON subscription_monetary_segments(farm_id,term_id);

CREATE FUNCTION reject_monetary_basis_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Recognized monetary basis is immutable; use explicit reconciliation' USING ERRCODE='23514';
END;
$$;
CREATE TRIGGER monetary_basis_immutable BEFORE UPDATE OR DELETE ON subscription_monetary_segments
    FOR EACH ROW EXECUTE FUNCTION reject_monetary_basis_mutation();
