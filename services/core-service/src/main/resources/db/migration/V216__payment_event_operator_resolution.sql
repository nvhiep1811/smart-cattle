-- Expand only: record decisions about real incoming funds; never moves money or grants credit.
ALTER TABLE subscription_orders ADD CONSTRAINT uq_event_resolution_order_farm UNIQUE(id,farm_id);
ALTER TABLE subscription_payment_events ADD CONSTRAINT uq_event_resolution_money UNIQUE(id,subscription_order_id,amount,currency);

CREATE TABLE subscription_payment_event_resolution_actions (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    order_id UUID NOT NULL,
    payment_event_id UUID NOT NULL,
    version BIGINT NOT NULL,
    state VARCHAR(24) NOT NULL,
    amount_vnd BIGINT NOT NULL CHECK(amount_vnd>0 AND amount_vnd<=9007199254740991),
    currency VARCHAR(3) NOT NULL CHECK(currency='VND'),
    actor_id UUID NOT NULL REFERENCES users(id),
    idempotency_key VARCHAR(128) NOT NULL CHECK(length(idempotency_key)>0),
    request_fingerprint CHAR(64) NOT NULL CHECK(request_fingerprint ~ '^[a-f0-9]{64}$'),
    source_fingerprint CHAR(64) NOT NULL CHECK(source_fingerprint ~ '^[a-f0-9]{64}$'),
    evidence_reference VARCHAR(120) NOT NULL CHECK(evidence_reference ~ '^[A-Za-z0-9._:-]{3,120}$'),
    reason VARCHAR(500) NOT NULL CHECK(length(btrim(reason))>0),
    recorded_at TIMESTAMPTZ NOT NULL,
    UNIQUE(payment_event_id,version),
    UNIQUE(farm_id,actor_id,idempotency_key),
    FOREIGN KEY(order_id,farm_id) REFERENCES subscription_orders(id,farm_id),
    FOREIGN KEY(payment_event_id,order_id,amount_vnd,currency) REFERENCES subscription_payment_events(id,subscription_order_id,amount,currency),
    CHECK ((version=1 AND state IN ('APPLIED','REFUND_APPROVED')) OR (version=2 AND state='REFUND_RECORDED'))
);
CREATE INDEX idx_payment_event_resolution_order ON subscription_payment_event_resolution_actions(farm_id,order_id,payment_event_id,version);
CREATE TRIGGER payment_event_resolution_immutable BEFORE UPDATE OR DELETE ON subscription_payment_event_resolution_actions
    FOR EACH ROW EXECUTE FUNCTION reject_payment_resolution_history_mutation();

-- One completed outbound transfer can justify one refund, including the existing upgrade workflow.
CREATE TABLE subscription_payment_refund_evidence (
    normalized_reference VARCHAR(120) PRIMARY KEY CHECK(normalized_reference=lower(normalized_reference)),
    payment_event_id UUID NOT NULL UNIQUE REFERENCES subscription_payment_events(id),
    source_kind VARCHAR(16) NOT NULL CHECK(source_kind IN ('UPGRADE','EVENT')),
    source_id UUID NOT NULL,
    recorded_at TIMESTAMPTZ NOT NULL,
    UNIQUE(source_kind,source_id)
);
INSERT INTO subscription_payment_refund_evidence(normalized_reference,payment_event_id,source_kind,source_id,recorded_at)
    SELECT lower(a.evidence_reference),p.payment_event_id,'UPGRADE',p.id,a.recorded_at
    FROM subscription_payment_resolution_actions a JOIN subscription_payment_resolutions p ON p.id=a.resolution_id
    WHERE a.step=2;
CREATE TRIGGER payment_refund_evidence_immutable BEFORE UPDATE OR DELETE ON subscription_payment_refund_evidence
    FOR EACH ROW EXECUTE FUNCTION reject_payment_resolution_history_mutation();

CREATE FUNCTION enforce_event_resolution_transition() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    -- Match the service lock order; concurrent event decisions serialize with application/closure.
    PERFORM 1 FROM farms WHERE id=NEW.farm_id FOR UPDATE;
    PERFORM 1 FROM subscription_orders WHERE id=NEW.order_id AND farm_id=NEW.farm_id FOR UPDATE;
    IF EXISTS(SELECT 1 FROM subscription_payment_resolutions WHERE payment_event_id=NEW.payment_event_id) THEN
        RAISE EXCEPTION 'Primary upgrade funds require their customer choice resolution';
    END IF;
    IF NEW.version=2 AND NOT EXISTS(SELECT 1 FROM subscription_payment_event_resolution_actions a
        WHERE a.payment_event_id=NEW.payment_event_id AND a.version=1 AND a.state='REFUND_APPROVED'
          AND a.source_fingerprint=NEW.source_fingerprint AND a.amount_vnd=NEW.amount_vnd
          AND a.order_id=NEW.order_id AND a.farm_id=NEW.farm_id) THEN
        RAISE EXCEPTION 'Refund recording requires its exact immutable approval';
    END IF;
    IF NEW.state='REFUND_RECORDED' THEN
        INSERT INTO subscription_payment_refund_evidence(normalized_reference,payment_event_id,source_kind,source_id,recorded_at)
            VALUES(lower(NEW.evidence_reference),NEW.payment_event_id,'EVENT',NEW.id,NEW.recorded_at);
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER payment_event_resolution_transition BEFORE INSERT ON subscription_payment_event_resolution_actions
    FOR EACH ROW EXECUTE FUNCTION enforce_event_resolution_transition();

CREATE FUNCTION register_upgrade_refund_evidence() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.step=2 THEN
        INSERT INTO subscription_payment_refund_evidence(normalized_reference,payment_event_id,source_kind,source_id,recorded_at)
            SELECT lower(NEW.evidence_reference),p.payment_event_id,'UPGRADE',p.id,NEW.recorded_at
            FROM subscription_payment_resolutions p WHERE p.id=NEW.resolution_id AND p.farm_id=NEW.farm_id;
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER upgrade_refund_evidence BEFORE INSERT ON subscription_payment_resolution_actions
    FOR EACH ROW EXECUTE FUNCTION register_upgrade_refund_evidence();

-- Ordinary payments can close only after an evidenced refund; eligibility is enforced by the command.
ALTER TABLE subscription_orders DROP CONSTRAINT ck_order_resolved_without_entitlement;
ALTER TABLE subscription_orders ADD CONSTRAINT ck_order_resolved_without_entitlement CHECK(
    status<>'PAYMENT_RESOLVED' OR (settlement_applied_at IS NULL AND
        ((operation='UPGRADE' AND payable_vnd>0) OR (operation<>'UPGRADE' AND provider_request IS NOT NULL))));
