-- Expand only: legacy Free inventory is captured by an explicit operator cutover, not at app startup.
ALTER TABLE farms DROP CONSTRAINT farms_status_check;
ALTER TABLE farms ADD CONSTRAINT farms_status_check
    CHECK (status IN ('ACTIVE','PENDING_ACTIVATION','SUSPENDED','CLOSED'));

ALTER TABLE farm_creation_receipts ALTER COLUMN authorizing_farm_id DROP NOT NULL;
ALTER TABLE farm_creation_receipts ADD COLUMN fingerprint_version SMALLINT NOT NULL DEFAULT 1
    CHECK (fingerprint_version IN (1,2));

CREATE TABLE onboarding_policy_cutovers (
    singleton BOOLEAN PRIMARY KEY DEFAULT TRUE CHECK (singleton),
    phase VARCHAR(10) NOT NULL DEFAULT 'LEGACY' CHECK (phase IN ('LEGACY','ACTIVE')),
    cutoff_at TIMESTAMPTZ,
    manifest_sha256 CHAR(64) CHECK (manifest_sha256 ~ '^[0-9a-f]{64}$'),
    captured_farm_count BIGINT CHECK (captured_farm_count >= 0),
    activated_at TIMESTAMPTZ,
    CHECK ((phase='LEGACY' AND cutoff_at IS NULL AND manifest_sha256 IS NULL
            AND captured_farm_count IS NULL AND activated_at IS NULL)
        OR (phase='ACTIVE' AND cutoff_at IS NOT NULL AND manifest_sha256 IS NOT NULL
            AND captured_farm_count IS NOT NULL AND activated_at IS NOT NULL))
);
INSERT INTO onboarding_policy_cutovers(singleton) VALUES (TRUE);

CREATE TABLE owner_free_allocations (
    owner_user_id UUID PRIMARY KEY REFERENCES users(id),
    farm_id UUID NOT NULL UNIQUE REFERENCES farms(id),
    granted_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    source VARCHAR(20) NOT NULL DEFAULT 'NEW_OWNER' CHECK (source='NEW_OWNER'),
    FOREIGN KEY(farm_id,owner_user_id) REFERENCES farm_memberships(farm_id,user_id)
);

CREATE TABLE farm_free_legacy_inventory (
    farm_id UUID PRIMARY KEY REFERENCES farms(id),
    owner_user_id UUID NOT NULL REFERENCES users(id),
    captured_at TIMESTAMPTZ NOT NULL,
    manifest_sha256 CHAR(64) NOT NULL CHECK (manifest_sha256 ~ '^[0-9a-f]{64}$'),
    FOREIGN KEY(farm_id,owner_user_id) REFERENCES farm_memberships(farm_id,user_id)
);
CREATE INDEX idx_free_legacy_owner ON farm_free_legacy_inventory(owner_user_id);

CREATE FUNCTION protect_farm_free_proof() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE current_phase VARCHAR(10);
BEGIN
    IF TG_OP <> 'INSERT' THEN
        RAISE EXCEPTION 'Free eligibility proofs are immutable' USING ERRCODE='23514';
    END IF;
    SELECT phase INTO STRICT current_phase FROM onboarding_policy_cutovers WHERE singleton FOR SHARE;
    IF (TG_TABLE_NAME='farm_free_legacy_inventory' AND current_phase<>'LEGACY')
        OR (TG_TABLE_NAME='owner_free_allocations' AND current_phase<>'ACTIVE') THEN
        RAISE EXCEPTION 'Free eligibility proof is outside its admission window' USING ERRCODE='23514';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM farm_memberships
            WHERE farm_id=NEW.farm_id AND user_id=NEW.owner_user_id AND farm_role='FARM_OWNER') THEN
        RAISE EXCEPTION 'Free eligibility requires the farm owner' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER immutable_owner_free_allocation BEFORE INSERT OR UPDATE OR DELETE ON owner_free_allocations
    FOR EACH ROW EXECUTE FUNCTION protect_farm_free_proof();
CREATE TRIGGER immutable_farm_free_legacy BEFORE INSERT OR UPDATE OR DELETE ON farm_free_legacy_inventory
    FOR EACH ROW EXECUTE FUNCTION protect_farm_free_proof();

CREATE FUNCTION protect_onboarding_policy_cutover() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'UPDATE' OR OLD.phase='ACTIVE' OR NEW.phase<>'ACTIVE' THEN
        RAISE EXCEPTION 'Onboarding cutover is irreversible' USING ERRCODE='23514';
    END IF;
    IF NEW.captured_farm_count <> (SELECT count(*) FROM farm_free_legacy_inventory)
        OR EXISTS (SELECT 1 FROM farm_free_legacy_inventory WHERE manifest_sha256<>NEW.manifest_sha256
            OR captured_at<>NEW.cutoff_at) THEN
        RAISE EXCEPTION 'Onboarding cutover inventory does not match its manifest' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER immutable_onboarding_cutover BEFORE UPDATE OR DELETE ON onboarding_policy_cutovers
    FOR EACH ROW EXECUTE FUNCTION protect_onboarding_policy_cutover();
