-- Additive scope proof; do not reanalyse or backfill historical diagnoses.
ALTER TABLE diagnosis_records ADD COLUMN input_assessment JSONB;
ALTER TABLE diagnosis_records ADD CONSTRAINT ck_diagnosis_input_assessment_object
    CHECK (input_assessment IS NULL OR jsonb_typeof(input_assessment) = 'object');

CREATE FUNCTION preserve_diagnosis_input_assessment_snapshot()
RETURNS trigger
LANGUAGE plpgsql
AS $$
DECLARE
    preview_input_assessment JSONB;
BEGIN
    IF NEW.input_assessment IS NULL THEN
        EXECUTE format(
            'SELECT result->''inputAssessment'' FROM %I.diagnosis_previews WHERE farm_id=$1 AND id=$2',
            TG_TABLE_SCHEMA)
            INTO preview_input_assessment USING NEW.farm_id, NEW.preview_id;
        IF jsonb_typeof(preview_input_assessment) = 'object' THEN
            NEW.input_assessment := preview_input_assessment;
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_preserve_diagnosis_input_assessment_snapshot
BEFORE INSERT ON diagnosis_records
FOR EACH ROW EXECUTE FUNCTION preserve_diagnosis_input_assessment_snapshot();
