-- Existing receipts describe legacy ACTIVE/default enrollment; preserve their original fingerprint.
ALTER TABLE farm_creation_receipts
    ADD COLUMN initial_farm_status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE'
        CHECK (initial_farm_status IN ('ACTIVE','PENDING_ACTIVATION')),
    ADD COLUMN initial_access_state VARCHAR(20) NOT NULL DEFAULT 'FREE'
        CHECK (initial_access_state IN ('FREE','PENDING_PAYMENT')),
    ADD CONSTRAINT farm_creation_result_state_check CHECK (
        (initial_farm_status='ACTIVE' AND initial_access_state='FREE')
        OR (initial_farm_status='PENDING_ACTIVATION' AND initial_access_state='PENDING_PAYMENT'));
