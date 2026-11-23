-- Expand only. No existing order/entitlement is converted by this migration.
ALTER TABLE farm_entitlement_terms ADD CONSTRAINT uq_credit_term_farm UNIQUE(id,farm_id);

CREATE TABLE subscription_credit_accounts (
    farm_id UUID PRIMARY KEY REFERENCES farms(id),
    balance_vnd BIGINT NOT NULL DEFAULT 0 CHECK (balance_vnd>=0),
    reserved_vnd BIGINT NOT NULL DEFAULT 0 CHECK (reserved_vnd>=0 AND reserved_vnd<=balance_vnd),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version>=0)
);

CREATE TABLE subscription_credit_reservations (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES subscription_credit_accounts(farm_id),
    request_fingerprint CHAR(64) NOT NULL CHECK (request_fingerprint ~ '^[a-f0-9]{64}$'),
    amount_vnd BIGINT NOT NULL CHECK (amount_vnd>=0),
    status VARCHAR(16) NOT NULL DEFAULT 'HELD' CHECK (status IN ('HELD','CONSUMED','RELEASED')),
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    resolved_at TIMESTAMPTZ,
    UNIQUE(id,farm_id),
    CHECK (expires_at>created_at),
    CHECK ((status='HELD' AND resolved_at IS NULL) OR (status<>'HELD' AND resolved_at IS NOT NULL))
);
CREATE INDEX idx_credit_reservation_due ON subscription_credit_reservations(expires_at,id) WHERE status='HELD';

CREATE TABLE subscription_credit_journal (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES subscription_credit_accounts(farm_id),
    idempotency_key VARCHAR(128) NOT NULL CHECK (length(idempotency_key)>0),
    request_fingerprint CHAR(64) NOT NULL CHECK (request_fingerprint ~ '^[a-f0-9]{64}$'),
    kind VARCHAR(16) NOT NULL CHECK (kind IN ('CONVERSION','CHARGE','REVERSAL')),
    delta_vnd BIGINT NOT NULL CHECK (delta_vnd <> '-9223372036854775808'::bigint),
    source_term_id UUID,
    reservation_id UUID,
    reverses_entry_id UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(farm_id,idempotency_key),
    UNIQUE(id,farm_id),
    FOREIGN KEY(source_term_id,farm_id) REFERENCES farm_entitlement_terms(id,farm_id),
    FOREIGN KEY(reservation_id,farm_id) REFERENCES subscription_credit_reservations(id,farm_id),
    FOREIGN KEY(reverses_entry_id,farm_id) REFERENCES subscription_credit_journal(id,farm_id),
    CHECK ((kind='CONVERSION' AND delta_vnd>=0 AND source_term_id IS NOT NULL
                AND reservation_id IS NULL AND reverses_entry_id IS NULL)
        OR (kind='CHARGE' AND delta_vnd<=0 AND source_term_id IS NULL
                AND reservation_id IS NOT NULL AND reverses_entry_id IS NULL)
        OR (kind='REVERSAL' AND source_term_id IS NULL AND reservation_id IS NULL AND reverses_entry_id IS NOT NULL))
);
CREATE UNIQUE INDEX uq_credit_converted_term ON subscription_credit_journal(source_term_id) WHERE source_term_id IS NOT NULL;
CREATE UNIQUE INDEX uq_credit_charge_reservation ON subscription_credit_journal(reservation_id) WHERE reservation_id IS NOT NULL;
CREATE UNIQUE INDEX uq_credit_reversal ON subscription_credit_journal(reverses_entry_id) WHERE reverses_entry_id IS NOT NULL;

CREATE FUNCTION reject_credit_journal_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Credit journal history is immutable; append a compensating entry' USING ERRCODE='23514';
END;
$$;
CREATE TRIGGER credit_journal_immutable BEFORE UPDATE OR DELETE ON subscription_credit_journal
    FOR EACH ROW EXECUTE FUNCTION reject_credit_journal_mutation();
