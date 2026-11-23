CREATE TABLE sync_push_receipts (
    device_id UUID NOT NULL REFERENCES sync_devices(id),
    operation_id UUID NOT NULL,
    farm_id UUID NOT NULL REFERENCES farms(id),
    user_id UUID NOT NULL REFERENCES users(id),
    request_hash VARCHAR(64) NOT NULL,
    resource_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (device_id, operation_id)
);
CREATE INDEX idx_sync_push_receipts_farm ON sync_push_receipts(farm_id);
