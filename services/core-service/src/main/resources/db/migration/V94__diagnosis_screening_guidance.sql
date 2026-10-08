-- Additive advisory snapshot; no historical re-evaluation or confidence/policy change.
ALTER TABLE diagnosis_records ADD COLUMN screening_guidance JSONB;
ALTER TABLE diagnosis_records ADD CONSTRAINT ck_diagnosis_screening_guidance_object
    CHECK (screening_guidance IS NULL OR jsonb_typeof(screening_guidance) = 'object');

CREATE FUNCTION preserve_diagnosis_screening_guidance_snapshot()
RETURNS trigger
LANGUAGE plpgsql
AS $$
DECLARE
    preview_guidance JSONB;
BEGIN
    IF NEW.screening_guidance IS NULL THEN
        EXECUTE format(
            'SELECT result->''screeningGuidance'' FROM %I.diagnosis_previews WHERE farm_id=$1 AND id=$2',
            TG_TABLE_SCHEMA)
            INTO preview_guidance USING NEW.farm_id, NEW.preview_id;
        IF jsonb_typeof(preview_guidance) = 'object' THEN
            NEW.screening_guidance := preview_guidance;
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_preserve_diagnosis_screening_guidance_snapshot
BEFORE INSERT ON diagnosis_records
FOR EACH ROW EXECUTE FUNCTION preserve_diagnosis_screening_guidance_snapshot();
