-- Keep authenticated observations even when inadmissible; one bad observation cannot own the proof slot.
CREATE TABLE subscription_upgrade_time_observations (
    payment_event_id UUID NOT NULL,
    settlement_id UUID NOT NULL,
    order_id UUID NOT NULL,
    farm_id UUID NOT NULL,
    source_event_hash VARCHAR(64) NOT NULL CHECK(length(source_event_hash)>0),
    raw_time VARCHAR(64) NOT NULL CHECK(length(raw_time)>0),
    received_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(payment_event_id,source_event_hash),
    FOREIGN KEY(settlement_id,payment_event_id,order_id,farm_id)
        REFERENCES subscription_payment_settlements(id,payment_event_id,subscription_order_id,farm_id)
);
CREATE INDEX idx_upgrade_time_observation_farm ON subscription_upgrade_time_observations(farm_id,payment_event_id);
CREATE TRIGGER upgrade_time_observation_immutable BEFORE UPDATE OR DELETE ON subscription_upgrade_time_observations
    FOR EACH ROW EXECUTE FUNCTION reject_monetary_basis_mutation();

ALTER TABLE subscription_payment_events DROP CONSTRAINT subscription_payment_events_state_check;
ALTER TABLE subscription_payment_events ADD CONSTRAINT subscription_payment_events_state_check
    CHECK(state IN ('UNMATCHED','REJECTED','VERIFIED','APPLIED','REQUIRES_RECONCILIATION'));
CREATE INDEX idx_payment_event_reconciliation_queue ON subscription_payment_events(received_at,id)
    WHERE state='REQUIRES_RECONCILIATION';
