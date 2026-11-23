-- No inferred payment time and no automatic entitlement/credit grants.
ALTER TABLE subscription_upgrade_quotes ADD COLUMN reconciliation_reason VARCHAR(32)
    CHECK(reconciliation_reason IS NULL OR reconciliation_reason IN
        ('BINDING','CONFIGURATION','TIME_UNPROVEN','TIMING','BASIS','CREDIT','FARM'));

CREATE TABLE subscription_upgrade_time_evidence (
    payment_event_id UUID PRIMARY KEY,
    settlement_id UUID NOT NULL UNIQUE,
    order_id UUID NOT NULL,
    farm_id UUID NOT NULL,
    source_event_hash VARCHAR(64) NOT NULL CHECK(length(source_event_hash)>0),
    raw_time VARCHAR(64) NOT NULL CHECK(length(raw_time)>0),
    received_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY(settlement_id,payment_event_id,order_id,farm_id)
        REFERENCES subscription_payment_settlements(id,payment_event_id,subscription_order_id,farm_id)
);
CREATE INDEX idx_upgrade_time_evidence_farm ON subscription_upgrade_time_evidence(farm_id,payment_event_id);
CREATE TRIGGER upgrade_time_evidence_immutable BEFORE UPDATE OR DELETE ON subscription_upgrade_time_evidence
    FOR EACH ROW EXECUTE FUNCTION reject_monetary_basis_mutation();
