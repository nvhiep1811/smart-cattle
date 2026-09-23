CREATE TABLE sync_farm_counters (
    farm_id UUID PRIMARY KEY REFERENCES farms(id),
    last_sequence BIGINT NOT NULL DEFAULT 0 CHECK (last_sequence >= 0),
    retention_floor BIGINT NOT NULL DEFAULT 0,
    CHECK (retention_floor >= 0 AND retention_floor <= last_sequence)
);

CREATE TABLE sync_change_logs (
    farm_id UUID NOT NULL REFERENCES farms(id),
    sequence BIGINT NOT NULL CHECK (sequence > 0),
    entity_type VARCHAR(40) NOT NULL,
    entity_id UUID NOT NULL,
    operation VARCHAR(8) NOT NULL CHECK (operation IN ('UPSERT','DELETE')),
    payload JSONB,
    device_id UUID REFERENCES sync_devices(id),
    changed_by UUID REFERENCES users(id),
    changed_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (farm_id, sequence),
    CHECK ((operation='DELETE' AND payload IS NULL) OR
           (operation='UPSERT' AND payload IS NOT NULL AND jsonb_typeof(payload)='object'))
);
CREATE INDEX idx_sync_change_logs_retention ON sync_change_logs(farm_id, changed_at, sequence);
