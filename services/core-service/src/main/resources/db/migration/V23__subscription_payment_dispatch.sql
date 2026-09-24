-- Retain all existing local orders. No payment or entitlement is applied here.
ALTER TABLE subscription_orders DROP CONSTRAINT subscription_orders_status_check;
ALTER TABLE subscription_orders ADD CONSTRAINT subscription_orders_status_check
    CHECK (status IN ('PREPARED','EXPIRED','CREATING','PENDING','RECONCILIATION_REQUIRED'));
CREATE SEQUENCE subscription_provider_order_code_seq MAXVALUE 9007199254740991 NO CYCLE;
ALTER TABLE subscription_orders
    ADD COLUMN provider_order_code BIGINT UNIQUE,
    ADD COLUMN provider_channel VARCHAR(128),
    ADD COLUMN dispatch_token UUID UNIQUE,
    ADD COLUMN dispatched_at TIMESTAMPTZ,
    ADD COLUMN provider_request JSONB,
    ADD COLUMN provider_link JSONB;
ALTER TABLE subscription_orders ADD CONSTRAINT subscription_dispatch_binding CHECK (
    (status IN ('PREPARED','EXPIRED') AND provider_order_code IS NULL AND provider_channel IS NULL
        AND dispatch_token IS NULL AND dispatched_at IS NULL AND provider_request IS NULL AND provider_link IS NULL)
    OR
    (status IN ('CREATING','PENDING','RECONCILIATION_REQUIRED') AND provider_order_code IS NOT NULL
        AND provider_order_code BETWEEN 1 AND 9007199254740991 AND provider_channel IS NOT NULL
        AND length(provider_channel)>0 AND dispatch_token IS NOT NULL AND dispatched_at IS NOT NULL
        AND provider_request IS NOT NULL AND jsonb_typeof(provider_request)='object'
        AND (provider_link IS NULL OR jsonb_typeof(provider_link)='object')
        AND (status <> 'PENDING' OR provider_link IS NOT NULL))
);
DROP INDEX uq_subscription_order_unresolved;
CREATE UNIQUE INDEX uq_subscription_order_unresolved ON subscription_orders(farm_id)
    WHERE status IN ('PREPARED','CREATING','PENDING','RECONCILIATION_REQUIRED');
