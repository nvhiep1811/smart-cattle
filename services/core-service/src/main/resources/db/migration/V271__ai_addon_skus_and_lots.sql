-- P6 additive schema: Vision-only AI Add-on SKUs, separate add-on order boundary (High 04),
-- owner credit lots (earliest-expiring first), immutable ledger, and V270 allocation extension.
-- Strictly NO AGENT add-on SKU; add-on orders never touch subscription_orders, owner_plan_terms, MRR, or renewal emails.

CREATE TABLE ai_addon_skus (
    id UUID PRIMARY KEY,
    code VARCHAR(50) NOT NULL UNIQUE,
    name VARCHAR(120) NOT NULL,
    meter VARCHAR(10) NOT NULL CHECK (meter = 'VISION'),
    credits BIGINT NOT NULL CHECK (credits > 0),
    price_vnd BIGINT NOT NULL CHECK (price_vnd > 0 AND price_vnd <= 999999999999),
    currency VARCHAR(3) NOT NULL DEFAULT 'VND' CHECK (currency = 'VND'),
    validity_days INT NOT NULL CHECK (validity_days BETWEEN 1 AND 3650),
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('DRAFT', 'ACTIVE', 'DISABLED')),
    revision BIGINT NOT NULL DEFAULT 1 CHECK (revision > 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE ai_addon_sku_audit_logs (
    id UUID PRIMARY KEY,
    sku_id UUID NOT NULL REFERENCES ai_addon_skus(id) ON DELETE CASCADE,
    actor_user_id UUID NOT NULL REFERENCES users(id),
    action VARCHAR(30) NOT NULL,
    previous_snapshot JSONB,
    new_snapshot JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

INSERT INTO ai_addon_skus(id, code, name, meter, credits, price_vnd, currency, validity_days, status, revision)
VALUES
    ('a1000000-0000-4000-8000-000000000001', 'VISION_ADDON_S',  'Gói bổ sung 400 ảnh AI',    'VISION',   400,  30000, 'VND', 90, 'ACTIVE', 1),
    ('a1000000-0000-4000-8000-000000000002', 'VISION_ADDON_M',  'Gói bổ sung 2.000 ảnh AI',  'VISION',  2000, 120000, 'VND', 90, 'ACTIVE', 1),
    ('a1000000-0000-4000-8000-000000000003', 'VISION_ADDON_L',  'Gói bổ sung 4.000 ảnh AI',  'VISION',  4000, 200000, 'VND', 90, 'ACTIVE', 1),
    ('a1000000-0000-4000-8000-000000000004', 'VISION_ADDON_XL', 'Gói bổ sung 10.000 ảnh AI', 'VISION', 10000, 450000, 'VND', 90, 'ACTIVE', 1)
ON CONFLICT (code) DO NOTHING;

-- High 04: Dedicated add-on order table completely isolated from subscription_orders and owner_plan_terms.
CREATE TABLE ai_addon_orders (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    owner_user_id UUID NOT NULL REFERENCES users(id),
    actor_id UUID NOT NULL REFERENCES users(id),
    idempotency_key VARCHAR(120) NOT NULL,
    sku_id UUID NOT NULL REFERENCES ai_addon_skus(id),
    sku_code VARCHAR(50) NOT NULL,
    sku_revision BIGINT NOT NULL CHECK (sku_revision > 0),
    meter VARCHAR(10) NOT NULL CHECK (meter = 'VISION'),
    credits BIGINT NOT NULL CHECK (credits > 0),
    amount_vnd BIGINT NOT NULL CHECK (amount_vnd > 0 AND amount_vnd <= 999999999999),
    currency VARCHAR(3) NOT NULL DEFAULT 'VND' CHECK (currency = 'VND'),
    validity_days INT NOT NULL CHECK (validity_days BETWEEN 1 AND 3650),
    status VARCHAR(20) NOT NULL CHECK (status IN ('PREPARED', 'PENDING', 'PAID', 'EXPIRED', 'CANCELLED')),
    provider_channel VARCHAR(40),
    provider_order_code BIGINT,
    provider_reference VARCHAR(200),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMPTZ NOT NULL,
    settled_at TIMESTAMPTZ,
    UNIQUE (farm_id, actor_id, idempotency_key)
);

CREATE UNIQUE INDEX uq_ai_addon_orders_provider_code
    ON ai_addon_orders(provider_channel, provider_order_code)
    WHERE provider_order_code IS NOT NULL;

CREATE INDEX idx_ai_addon_orders_owner
    ON ai_addon_orders(owner_user_id, created_at DESC);

CREATE TABLE owner_ai_addon_lots (
    id UUID PRIMARY KEY,
    owner_user_id UUID NOT NULL REFERENCES users(id),
    meter VARCHAR(10) NOT NULL CHECK (meter = 'VISION'),
    source_order_id UUID NOT NULL UNIQUE REFERENCES ai_addon_orders(id),
    initial_credits BIGINT NOT NULL CHECK (initial_credits > 0),
    remaining_credits BIGINT NOT NULL CHECK (remaining_credits >= 0 AND remaining_credits <= initial_credits),
    reserved_credits BIGINT NOT NULL DEFAULT 0 CHECK (reserved_credits >= 0 AND reserved_credits <= remaining_credits),
    granted_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_owner_ai_addon_lot_interval CHECK (
        isfinite(granted_at) AND isfinite(expires_at) AND expires_at > granted_at
    )
);

CREATE INDEX idx_owner_ai_addon_lots_active
    ON owner_ai_addon_lots(owner_user_id, meter, expires_at ASC, id ASC)
    WHERE remaining_credits > 0;

CREATE TABLE owner_ai_addon_ledger (
    id UUID PRIMARY KEY,
    lot_id UUID NOT NULL REFERENCES owner_ai_addon_lots(id),
    owner_user_id UUID NOT NULL REFERENCES users(id),
    operation_id UUID,
    event_type VARCHAR(20) NOT NULL CHECK (event_type IN ('GRANT', 'RESERVE', 'CONSUME', 'RELEASE', 'EXPIRE')),
    delta BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_owner_ai_addon_ledger_lot
    ON owner_ai_addon_ledger(lot_id, created_at DESC);

-- Extend V270 owner_ai_operation_allocations to support ADDON_LOT as an exclusive single source per operation.
ALTER TABLE owner_ai_operation_allocations
    ADD COLUMN addon_lot_id UUID REFERENCES owner_ai_addon_lots(id);

ALTER TABLE owner_ai_operation_allocations
    DROP CONSTRAINT IF EXISTS owner_ai_operation_allocations_source_check;

ALTER TABLE owner_ai_operation_allocations
    DROP CONSTRAINT IF EXISTS ck_owner_ai_alloc_source;

ALTER TABLE owner_ai_operation_allocations
    ADD CONSTRAINT ck_owner_ai_alloc_source_enum CHECK (source IN ('PLAN_WINDOW', 'ADDON_LOT'));

ALTER TABLE owner_ai_operation_allocations
    ADD CONSTRAINT ck_owner_ai_alloc_source CHECK (
        state = 'RELEASED'
        OR (source = 'PLAN_WINDOW' AND window_id IS NOT NULL AND addon_lot_id IS NULL)
        OR (source = 'ADDON_LOT' AND addon_lot_id IS NOT NULL AND window_id IS NULL)
    );

CREATE INDEX idx_owner_ai_alloc_addon_lot
    ON owner_ai_operation_allocations(addon_lot_id)
    WHERE addon_lot_id IS NOT NULL;
