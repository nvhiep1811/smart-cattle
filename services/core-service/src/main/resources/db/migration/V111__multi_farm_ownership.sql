-- Existing membership/listing/tenant policies stay intact. One farm still has at most one Owner.
DROP INDEX uq_owner_primary_farm;
CREATE INDEX idx_memberships_owned_user ON farm_memberships(user_id) WHERE farm_role='FARM_OWNER';

-- The composite FK binds the response membership to the exact actor and newly created farm.
ALTER TABLE farm_memberships ADD CONSTRAINT uq_farm_membership_creation_identity UNIQUE(id,farm_id,user_id);
CREATE TABLE farm_creation_receipts (
    user_id UUID NOT NULL REFERENCES users(id),
    command_key UUID NOT NULL,
    request_hash CHAR(64) NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    authorizing_farm_id UUID NOT NULL REFERENCES farms(id),
    farm_id UUID NOT NULL UNIQUE REFERENCES farms(id),
    membership_id UUID NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY(user_id,command_key),
    FOREIGN KEY(membership_id,farm_id,user_id) REFERENCES farm_memberships(id,farm_id,user_id)
);

-- Immutable metadata-only audit/tombstone. No body, address, bearer, key material or response JSON.
CREATE FUNCTION protect_farm_creation_receipt() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Farm creation receipts are immutable' USING ERRCODE='23514';
END;
$$;
CREATE TRIGGER immutable_farm_creation_receipt BEFORE UPDATE OR DELETE ON farm_creation_receipts
    FOR EACH ROW EXECUTE FUNCTION protect_farm_creation_receipt();
