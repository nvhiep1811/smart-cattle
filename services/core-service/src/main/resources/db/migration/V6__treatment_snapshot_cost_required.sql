-- V5 is already applied. Close SQL CHECK's NULL/UNKNOWN loophole additively.
-- Do not fabricate historical amounts: inconsistent existing rows must be reviewed.
ALTER TABLE treatment_records ADD CONSTRAINT ck_treatment_medication_cost_required
    CHECK (medication_id IS NULL OR cost_amount IS NOT NULL);
