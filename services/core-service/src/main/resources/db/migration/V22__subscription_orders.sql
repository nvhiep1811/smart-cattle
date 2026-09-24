-- Local preparation only. Provider dispatch/settlement requires a later migration.
CREATE TABLE subscription_orders (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    actor_id UUID NOT NULL REFERENCES users(id),
    idempotency_key VARCHAR(128) NOT NULL CHECK (length(idempotency_key) > 0),
    plan_id UUID NOT NULL REFERENCES service_plans(id),
    plan_version BIGINT NOT NULL CHECK (plan_version >= 0),
    operation VARCHAR(20) NOT NULL CHECK (operation IN ('PURCHASE','RENEW','CHANGE')),
    offer JSONB NOT NULL CHECK (jsonb_typeof(offer) = 'object'),
    basis_subscription_id UUID REFERENCES farm_subscriptions(id),
    basis_expires_at TIMESTAMPTZ,
    status VARCHAR(20) NOT NULL CHECK (status IN ('PREPARED','EXPIRED')),
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL CHECK (expires_at > created_at),
    UNIQUE(farm_id, actor_id, idempotency_key)
);
CREATE UNIQUE INDEX uq_subscription_order_unresolved ON subscription_orders(farm_id) WHERE status='PREPARED';
CREATE INDEX idx_subscription_orders_farm ON subscription_orders(farm_id, created_at, id);
