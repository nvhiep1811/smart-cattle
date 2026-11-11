-- Quotes are not payments, grants, or source conversions.
CREATE TABLE subscription_upgrade_quotes (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    actor_id UUID NOT NULL REFERENCES users(id),
    idempotency_key VARCHAR(128) NOT NULL CHECK (length(idempotency_key)>0),
    request_fingerprint CHAR(64) NOT NULL CHECK (request_fingerprint ~ '^[a-f0-9]{64}$'),
    source_fingerprint CHAR(64) NOT NULL CHECK (source_fingerprint ~ '^[a-f0-9]{64}$'),
    target_plan_id UUID NOT NULL REFERENCES service_plans(id),
    target_plan_version BIGINT NOT NULL CHECK (target_plan_version>=0),
    target_policy JSONB NOT NULL CHECK (subscription_entitlement_policy_valid(target_policy)),
    target_policy_revision BIGINT NOT NULL CHECK (target_policy_revision>0),
    target_offer JSONB NOT NULL CHECK (jsonb_typeof(target_offer)='object' AND length(target_offer::text)<=65536),
    source_manifest JSONB NOT NULL CHECK (jsonb_typeof(source_manifest)='array' AND length(source_manifest::text)<=1048576),
    response_snapshot JSONB NOT NULL CHECK (jsonb_typeof(response_snapshot)='object' AND length(response_snapshot::text)<=1048576),
    quoted_at TIMESTAMPTZ NOT NULL,
    payment_deadline TIMESTAMPTZ NOT NULL CHECK (payment_deadline>quoted_at),
    checkout_order_id UUID UNIQUE,
    status VARCHAR(32) NOT NULL DEFAULT 'PREPARED'
        CHECK (status IN ('PREPARED','CHECKOUT','APPLIED','EXPIRED','CANCELLED','REQUIRES_RECONCILIATION')),
    UNIQUE(farm_id,actor_id,idempotency_key),
    FOREIGN KEY(id,farm_id) REFERENCES subscription_credit_reservations(id,farm_id),
    FOREIGN KEY(farm_id,checkout_order_id,target_plan_id) REFERENCES subscription_orders(farm_id,id,plan_id),
    CHECK (status<>'PREPARED' OR checkout_order_id IS NULL)
);
CREATE UNIQUE INDEX uq_open_upgrade_quote ON subscription_upgrade_quotes(farm_id)
    WHERE status IN ('PREPARED','CHECKOUT','REQUIRES_RECONCILIATION');
CREATE INDEX idx_upgrade_quote_local_expiry ON subscription_upgrade_quotes(payment_deadline,id)
    WHERE status='PREPARED' AND checkout_order_id IS NULL;

CREATE FUNCTION protect_upgrade_quote_snapshot() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF ROW(NEW.id,NEW.farm_id,NEW.actor_id,NEW.idempotency_key,NEW.request_fingerprint,NEW.source_fingerprint,
        NEW.target_plan_id,NEW.target_plan_version,NEW.target_policy,NEW.target_policy_revision,
        NEW.target_offer,NEW.source_manifest,NEW.response_snapshot,NEW.quoted_at,NEW.payment_deadline)
        IS DISTINCT FROM
        ROW(OLD.id,OLD.farm_id,OLD.actor_id,OLD.idempotency_key,OLD.request_fingerprint,OLD.source_fingerprint,
        OLD.target_plan_id,OLD.target_plan_version,OLD.target_policy,OLD.target_policy_revision,
        OLD.target_offer,OLD.source_manifest,OLD.response_snapshot,OLD.quoted_at,OLD.payment_deadline)
        OR (OLD.checkout_order_id IS NOT NULL AND NEW.checkout_order_id IS DISTINCT FROM OLD.checkout_order_id) THEN
        RAISE EXCEPTION 'Upgrade quote snapshot is immutable' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER upgrade_quote_snapshot_immutable BEFORE UPDATE ON subscription_upgrade_quotes
    FOR EACH ROW EXECUTE FUNCTION protect_upgrade_quote_snapshot();
