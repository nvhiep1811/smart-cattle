-- A farm-local roster alias, never a mutation of the shared login account.
ALTER TABLE farm_memberships ADD COLUMN farm_display_name VARCHAR(150);
ALTER TABLE farm_memberships ADD CONSTRAINT ck_membership_display_name
    CHECK (farm_display_name IS NULL OR farm_display_name ~ '[^[:space:]]');
