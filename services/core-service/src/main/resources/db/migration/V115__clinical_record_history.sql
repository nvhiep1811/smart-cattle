-- Additive current projections plus immutable application-level correction history.
ALTER TABLE treatment_records ADD COLUMN record_status VARCHAR(8) NOT NULL DEFAULT 'ACTIVE'
    CHECK (record_status IN ('ACTIVE','VOIDED'));
ALTER TABLE treatment_records ADD COLUMN record_version BIGINT NOT NULL DEFAULT 0 CHECK (record_version>=0);
ALTER TABLE treatment_records ADD COLUMN updated_at TIMESTAMPTZ;
UPDATE treatment_records SET updated_at=created_at;
ALTER TABLE treatment_records ALTER COLUMN updated_at SET DEFAULT clock_timestamp();
ALTER TABLE treatment_records ALTER COLUMN updated_at SET NOT NULL;

CREATE TABLE clinical_record_changes (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    record_type VARCHAR(12) NOT NULL CHECK (record_type IN ('CARE','HEALTH','TREATMENT','VACCINATION')),
    record_id UUID NOT NULL,
    operation VARCHAR(12) NOT NULL CHECK (operation IN ('COMPLETE','CORRECT','VOID')),
    before_version BIGINT NOT NULL CHECK (before_version>=0),
    after_version BIGINT NOT NULL CHECK (after_version=before_version+1),
    before_snapshot JSONB NOT NULL CHECK (jsonb_typeof(before_snapshot)='object'),
    after_snapshot JSONB NOT NULL CHECK (jsonb_typeof(after_snapshot)='object'),
    reason VARCHAR(2000) NOT NULL CHECK (length(trim(reason))>0),
    actor_id UUID NOT NULL REFERENCES users(id),
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE(farm_id,record_type,record_id,after_version)
);
CREATE INDEX idx_clinical_changes_page
    ON clinical_record_changes(farm_id,record_type,record_id,after_version DESC);
