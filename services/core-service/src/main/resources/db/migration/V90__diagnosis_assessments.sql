-- Operational assessment snapshot; old records deliberately remain unassessed.
ALTER TABLE diagnosis_records ADD COLUMN assessment JSONB;
ALTER TABLE diagnosis_records ADD CONSTRAINT ck_diagnosis_assessment_object
    CHECK (assessment IS NULL OR jsonb_typeof(assessment) = 'object');
