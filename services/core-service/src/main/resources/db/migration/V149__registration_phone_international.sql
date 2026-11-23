-- Farms outside Vietnam sign up too: the signup phone is any E.164 number, not only +84.
ALTER TABLE farm_registration_drafts
    DROP CONSTRAINT farm_registration_draft_phone,
    ADD CONSTRAINT farm_registration_draft_phone CHECK (phone IS NULL OR phone ~ '^\+[1-9][0-9]{6,14}$');

ALTER TABLE farm_registration_profiles
    DROP CONSTRAINT farm_registration_profile_phone,
    ADD CONSTRAINT farm_registration_profile_phone CHECK (phone IS NULL OR phone ~ '^\+[1-9][0-9]{6,14}$');
