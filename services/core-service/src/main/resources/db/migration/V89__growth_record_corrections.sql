ALTER TABLE growth_records ADD COLUMN version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0);
ALTER TABLE growth_records ADD COLUMN updated_at TIMESTAMPTZ;
UPDATE growth_records SET updated_at=created_at;
ALTER TABLE growth_records ALTER COLUMN updated_at SET DEFAULT now();
ALTER TABLE growth_records ALTER COLUMN updated_at SET NOT NULL;
ALTER TABLE growth_records ADD CONSTRAINT uq_growth_correction_scope UNIQUE(farm_id,cattle_id,id);

CREATE TABLE growth_record_corrections (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    cattle_id UUID NOT NULL,
    growth_record_id UUID NOT NULL,
    previous_version BIGINT NOT NULL CHECK(previous_version >= 0),
    version BIGINT NOT NULL CHECK(version=previous_version+1),
    actor_id UUID NOT NULL REFERENCES users(id),
    reason VARCHAR(1000) NOT NULL CHECK(length(trim(reason)) > 0),
    corrected_at TIMESTAMPTZ NOT NULL,
    before_values JSONB NOT NULL,
    after_values JSONB NOT NULL,
    FOREIGN KEY(farm_id,cattle_id,growth_record_id) REFERENCES growth_records(farm_id,cattle_id,id),
    UNIQUE(growth_record_id,version),
    CHECK(jsonb_typeof(before_values)='object' AND before_values ?& ARRAY['measuredAt','weightKg','note']
        AND before_values-ARRAY['measuredAt','weightKg','note']='{}'::jsonb),
    CHECK(jsonb_typeof(after_values)='object' AND after_values ?& ARRAY['measuredAt','weightKg','note']
        AND after_values-ARRAY['measuredAt','weightKg','note']='{}'::jsonb)
);
CREATE INDEX idx_growth_correction_history ON growth_record_corrections(farm_id,growth_record_id,corrected_at,id);
