-- Customer intent only. No cash credit, refund, reservation release or entitlement mutation.
ALTER TABLE subscription_upgrade_quotes ADD CONSTRAINT uq_resolution_quote_checkout UNIQUE(id,farm_id,checkout_order_id);
CREATE TABLE subscription_payment_resolutions (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    order_id UUID NOT NULL UNIQUE,
    quote_id UUID NOT NULL UNIQUE,
    settlement_id UUID NOT NULL UNIQUE,
    payment_event_id UUID NOT NULL UNIQUE,
    paid_amount_vnd BIGINT NOT NULL CHECK(paid_amount_vnd>0 AND paid_amount_vnd<=9007199254740991),
    currency VARCHAR(3) NOT NULL CHECK(currency='VND'),
    source_fingerprint CHAR(64) NOT NULL CHECK(source_fingerprint ~ '^[a-f0-9]{64}$'),
    current_version BIGINT NOT NULL CHECK(current_version>0),
    state VARCHAR(24) NOT NULL DEFAULT 'REQUESTED' CHECK(state='REQUESTED'),
    created_at TIMESTAMPTZ NOT NULL,
    UNIQUE(id,farm_id),
    FOREIGN KEY(settlement_id,payment_event_id,order_id,farm_id)
        REFERENCES subscription_payment_settlements(id,payment_event_id,subscription_order_id,farm_id),
    FOREIGN KEY(quote_id,farm_id,order_id) REFERENCES subscription_upgrade_quotes(id,farm_id,checkout_order_id)
);
CREATE TABLE subscription_payment_resolution_choices (
    resolution_id UUID NOT NULL,
    farm_id UUID NOT NULL,
    version BIGINT NOT NULL CHECK(version>0),
    actor_id UUID NOT NULL REFERENCES users(id),
    choice VARCHAR(20) NOT NULL CHECK(choice IN ('FARM_CREDIT','MANUAL_REFUND')),
    reason VARCHAR(500) NOT NULL CHECK(length(btrim(reason))>0),
    idempotency_key VARCHAR(128) NOT NULL CHECK(length(idempotency_key)>0),
    request_fingerprint CHAR(64) NOT NULL CHECK(request_fingerprint ~ '^[a-f0-9]{64}$'),
    requested_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY(resolution_id,version),
    UNIQUE(farm_id,actor_id,idempotency_key),
    FOREIGN KEY(resolution_id,farm_id) REFERENCES subscription_payment_resolutions(id,farm_id)
);
ALTER TABLE subscription_payment_resolutions ADD CONSTRAINT fk_resolution_current_choice
    FOREIGN KEY(id,current_version) REFERENCES subscription_payment_resolution_choices(resolution_id,version)
    DEFERRABLE INITIALLY DEFERRED;

CREATE FUNCTION reject_payment_resolution_history_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Payment resolution history is immutable';
END;
$$;
CREATE TRIGGER payment_resolution_choice_immutable BEFORE UPDATE OR DELETE ON subscription_payment_resolution_choices
    FOR EACH ROW EXECUTE FUNCTION reject_payment_resolution_history_mutation();

CREATE FUNCTION protect_payment_resolution_binding() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='DELETE' OR ROW(NEW.id,NEW.farm_id,NEW.order_id,NEW.quote_id,NEW.settlement_id,NEW.payment_event_id,
            NEW.paid_amount_vnd,NEW.currency,NEW.source_fingerprint,NEW.created_at)
        IS DISTINCT FROM ROW(OLD.id,OLD.farm_id,OLD.order_id,OLD.quote_id,OLD.settlement_id,OLD.payment_event_id,
            OLD.paid_amount_vnd,OLD.currency,OLD.source_fingerprint,OLD.created_at)
        OR OLD.state<>'REQUESTED' OR NEW.state<>'REQUESTED' OR NEW.current_version<>OLD.current_version+1 THEN
        RAISE EXCEPTION 'Payment resolution binding is immutable; choice version must advance exactly once';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER payment_resolution_binding_immutable BEFORE UPDATE OR DELETE ON subscription_payment_resolutions
    FOR EACH ROW EXECUTE FUNCTION protect_payment_resolution_binding();
