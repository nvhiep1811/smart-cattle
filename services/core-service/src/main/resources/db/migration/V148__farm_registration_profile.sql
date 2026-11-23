-- Signup facts beyond identity: the owner's contact phone, a herd size band for plan guidance,
-- and which terms the owner accepted. Pending drafts carry them until email verification.
ALTER TABLE farm_registration_drafts
    ADD COLUMN phone VARCHAR(16),
    ADD COLUMN herd_size VARCHAR(20),
    ADD COLUMN terms_version VARCHAR(32),
    ADD COLUMN terms_accepted_at TIMESTAMPTZ,
    ADD CONSTRAINT farm_registration_draft_herd_size
        CHECK (herd_size IS NULL OR herd_size IN ('UNDER_50', 'FROM_50_TO_200', 'OVER_200')),
    ADD CONSTRAINT farm_registration_draft_phone CHECK (phone IS NULL OR phone ~ '^\+84[0-9]{9}$');

CREATE TABLE farm_registration_profiles (
    farm_id UUID PRIMARY KEY REFERENCES farms(id) ON DELETE CASCADE,
    owner_user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    phone VARCHAR(16),
    herd_size VARCHAR(20),
    terms_version VARCHAR(32),
    terms_accepted_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT farm_registration_profile_herd_size
        CHECK (herd_size IS NULL OR herd_size IN ('UNDER_50', 'FROM_50_TO_200', 'OVER_200')),
    CONSTRAINT farm_registration_profile_phone CHECK (phone IS NULL OR phone ~ '^\+84[0-9]{9}$'),
    CONSTRAINT farm_registration_profile_terms CHECK ((terms_version IS NULL) = (terms_accepted_at IS NULL))
);

CREATE INDEX farm_registration_profile_owner_idx ON farm_registration_profiles(owner_user_id);
