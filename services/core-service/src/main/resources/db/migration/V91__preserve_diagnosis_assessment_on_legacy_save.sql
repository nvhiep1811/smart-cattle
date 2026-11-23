-- An older Core omits assessment from its INSERT after reading a new preview.
-- Preserve only that existing snapshot; do not re-evaluate or backfill history.
CREATE FUNCTION preserve_diagnosis_assessment_snapshot()
RETURNS trigger
LANGUAGE plpgsql
AS $$
DECLARE
    preview_assessment JSONB;
BEGIN
    IF NEW.assessment IS NULL THEN
        -- Bind to the triggering table's schema, not the connection's search_path.
        EXECUTE format(
            'SELECT result->''assessment'' FROM %I.diagnosis_previews WHERE farm_id=$1 AND id=$2',
            TG_TABLE_SCHEMA)
            INTO preview_assessment USING NEW.farm_id, NEW.preview_id;
        IF jsonb_typeof(preview_assessment) = 'object' THEN
            NEW.assessment := preview_assessment;
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_preserve_diagnosis_assessment_snapshot
BEFORE INSERT ON diagnosis_records
FOR EACH ROW EXECUTE FUNCTION preserve_diagnosis_assessment_snapshot();
