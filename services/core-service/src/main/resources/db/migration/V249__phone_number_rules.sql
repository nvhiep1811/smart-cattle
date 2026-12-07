-- One rule for phone numbers (common.phone.PhoneNumbers, web utils/phone.ts):
--   a worker's own phone (also their login) is a Vietnamese mobile in national form 0[35789]xxxxxxxx;
--   a relative's phone is a Vietnamese mobile or landline (02x + 8 digits) in national form;
--   a registration contact stays E.164 (V149), and a +84 one must be a Vietnamese mobile or landline.
-- Rows written before keep their value when it already reads as one of these; +84 / 84 forms become national.
-- A row that still does not fit is never dropped: the check is then added NOT VALID (new writes are checked,
-- old rows are reported) so a deploy never fails on old data.

UPDATE farm_worker_profiles SET phone = '0' || substring(phone FROM 4) WHERE phone ~ '^\+84[35789][0-9]{8}$';
UPDATE farm_worker_profiles SET phone = '0' || substring(phone FROM 3) WHERE phone ~ '^84[35789][0-9]{8}$';
UPDATE farm_worker_profiles SET emergency_phone = '0' || substring(emergency_phone FROM 4)
    WHERE emergency_phone ~ '^\+84([35789][0-9]{8}|2[0-9]{9})$';
UPDATE farm_worker_profiles SET emergency_phone = '0' || substring(emergency_phone FROM 3)
    WHERE emergency_phone ~ '^84([35789][0-9]{8}|2[0-9]{9})$';

ALTER TABLE farm_worker_profiles DROP CONSTRAINT farm_worker_profiles_phone_check;
ALTER TABLE farm_worker_profiles DROP CONSTRAINT farm_worker_profiles_emergency_phone_check;
ALTER TABLE farm_registration_drafts DROP CONSTRAINT farm_registration_draft_phone;
ALTER TABLE farm_registration_profiles DROP CONSTRAINT farm_registration_profile_phone;

DO $$
DECLARE
    bad INTEGER;
BEGIN
    SELECT count(*) INTO bad FROM farm_worker_profiles WHERE phone IS NOT NULL AND phone !~ '^0[35789][0-9]{8}$';
    IF bad = 0 THEN
        ALTER TABLE farm_worker_profiles ADD CONSTRAINT farm_worker_profiles_phone_vn_mobile
            CHECK (phone IS NULL OR phone ~ '^0[35789][0-9]{8}$');
    ELSE
        ALTER TABLE farm_worker_profiles ADD CONSTRAINT farm_worker_profiles_phone_vn_mobile
            CHECK (phone IS NULL OR phone ~ '^0[35789][0-9]{8}$') NOT VALID;
        RAISE NOTICE 'V249: % worker phone(s) are not Vietnamese mobiles; checked for new writes only', bad;
    END IF;

    SELECT count(*) INTO bad FROM farm_worker_profiles
        WHERE emergency_phone IS NOT NULL AND emergency_phone !~ '^0([35789][0-9]{8}|2[0-9]{9})$';
    IF bad = 0 THEN
        ALTER TABLE farm_worker_profiles ADD CONSTRAINT farm_worker_profiles_emergency_phone_vn
            CHECK (emergency_phone IS NULL OR emergency_phone ~ '^0([35789][0-9]{8}|2[0-9]{9})$');
    ELSE
        ALTER TABLE farm_worker_profiles ADD CONSTRAINT farm_worker_profiles_emergency_phone_vn
            CHECK (emergency_phone IS NULL OR emergency_phone ~ '^0([35789][0-9]{8}|2[0-9]{9})$') NOT VALID;
        RAISE NOTICE 'V249: % relative phone(s) are not Vietnamese numbers; checked for new writes only', bad;
    END IF;

    SELECT count(*) INTO bad FROM (
        SELECT phone FROM farm_registration_drafts UNION ALL SELECT phone FROM farm_registration_profiles) p
        WHERE phone IS NOT NULL AND NOT (phone ~ '^\+[1-9][0-9]{6,14}$'
            AND (phone !~ '^\+84' OR phone ~ '^\+84([35789][0-9]{8}|2[0-9]{9})$'));
    IF bad = 0 THEN
        ALTER TABLE farm_registration_drafts ADD CONSTRAINT farm_registration_draft_phone
            CHECK (phone IS NULL OR (phone ~ '^\+[1-9][0-9]{6,14}$'
                AND (phone !~ '^\+84' OR phone ~ '^\+84([35789][0-9]{8}|2[0-9]{9})$')));
        ALTER TABLE farm_registration_profiles ADD CONSTRAINT farm_registration_profile_phone
            CHECK (phone IS NULL OR (phone ~ '^\+[1-9][0-9]{6,14}$'
                AND (phone !~ '^\+84' OR phone ~ '^\+84([35789][0-9]{8}|2[0-9]{9})$')));
    ELSE
        ALTER TABLE farm_registration_drafts ADD CONSTRAINT farm_registration_draft_phone
            CHECK (phone IS NULL OR (phone ~ '^\+[1-9][0-9]{6,14}$'
                AND (phone !~ '^\+84' OR phone ~ '^\+84([35789][0-9]{8}|2[0-9]{9})$'))) NOT VALID;
        ALTER TABLE farm_registration_profiles ADD CONSTRAINT farm_registration_profile_phone
            CHECK (phone IS NULL OR (phone ~ '^\+[1-9][0-9]{6,14}$'
                AND (phone !~ '^\+84' OR phone ~ '^\+84([35789][0-9]{8}|2[0-9]{9})$'))) NOT VALID;
        RAISE NOTICE 'V249: % registration phone(s) do not fit; checked for new writes only', bad;
    END IF;
END;
$$;
