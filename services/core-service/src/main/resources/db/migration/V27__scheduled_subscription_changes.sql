CREATE TABLE farm_subscription_changes (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    source_order_id UUID NOT NULL UNIQUE REFERENCES subscription_orders(id),
    service_plan_id UUID NOT NULL REFERENCES service_plans(id),
    effective_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    status VARCHAR(20) NOT NULL CHECK (status IN ('SCHEDULED','APPLIED','RETRYABLE','CANCELLED')),
    created_at TIMESTAMPTZ NOT NULL,
    applied_at TIMESTAMPTZ,
    last_error VARCHAR(500),
    CHECK (expires_at > effective_at)
);
CREATE INDEX idx_farm_subscription_changes_due
    ON farm_subscription_changes(status,effective_at);
