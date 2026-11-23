ALTER TABLE sync_devices
    ADD COLUMN last_ack_sequence BIGINT NOT NULL DEFAULT 0 CHECK (last_ack_sequence >= 0);

-- Only complete change positions are ACK-able. Bootstrap page tokens are not stored here.
CREATE TABLE sync_cursors (
    token_hash VARCHAR(64) PRIMARY KEY CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    device_id UUID NOT NULL REFERENCES sync_devices(id) ON DELETE CASCADE,
    farm_id UUID NOT NULL REFERENCES farms(id),
    user_id UUID NOT NULL REFERENCES users(id),
    membership_id UUID NOT NULL REFERENCES farm_memberships(id),
    farm_role VARCHAR(20) NOT NULL CHECK (farm_role IN ('FARM_OWNER', 'FIELD_WORKER')),
    scope_version BIGINT NOT NULL CHECK (scope_version >= 0),
    protocol_version INTEGER NOT NULL CHECK (protocol_version > 0),
    sequence BIGINT NOT NULL CHECK (sequence >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    expires_at TIMESTAMPTZ NOT NULL DEFAULT (clock_timestamp() + INTERVAL '30 days'),
    CHECK (expires_at > created_at)
);
CREATE INDEX idx_sync_cursors_device ON sync_cursors(device_id);
CREATE INDEX idx_sync_cursors_expiry ON sync_cursors(expires_at);
