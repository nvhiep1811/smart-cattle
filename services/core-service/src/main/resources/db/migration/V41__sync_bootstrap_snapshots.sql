CREATE TABLE sync_snapshots (
    id UUID PRIMARY KEY,
    device_id UUID NOT NULL UNIQUE REFERENCES sync_devices(id) ON DELETE CASCADE,
    farm_id UUID NOT NULL REFERENCES farms(id),
    user_id UUID NOT NULL REFERENCES users(id),
    membership_id UUID NOT NULL REFERENCES farm_memberships(id),
    farm_role VARCHAR(20) NOT NULL CHECK (farm_role IN ('FARM_OWNER','FIELD_WORKER')),
    scope_version BIGINT NOT NULL CHECK (scope_version >= 0),
    protocol_version INTEGER NOT NULL CHECK (protocol_version > 0),
    watermark BIGINT NOT NULL CHECK (watermark >= 0),
    item_count INTEGER NOT NULL DEFAULT 0 CHECK (item_count BETWEEN 0 AND 100000),
    payload_bytes BIGINT NOT NULL DEFAULT 0 CHECK (payload_bytes BETWEEN 0 AND 67108864),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    expires_at TIMESTAMPTZ NOT NULL DEFAULT (clock_timestamp() + INTERVAL '1 hour'),
    CHECK (expires_at > created_at)
);
CREATE INDEX idx_sync_snapshots_expiry ON sync_snapshots(expires_at);
CREATE INDEX idx_sync_snapshots_retention ON sync_snapshots(farm_id,watermark);

CREATE TABLE sync_snapshot_items (
    snapshot_id UUID NOT NULL REFERENCES sync_snapshots(id) ON DELETE CASCADE,
    ordinal INTEGER NOT NULL CHECK (ordinal BETWEEN 1 AND 100000),
    entity_type VARCHAR(40) NOT NULL,
    entity_id UUID NOT NULL,
    payload JSONB NOT NULL CHECK (jsonb_typeof(payload)='object'),
    PRIMARY KEY(snapshot_id,ordinal),
    UNIQUE(snapshot_id,entity_type,entity_id)
);

-- Page positions are not ACK-able cursors. They expire with their owning snapshot.
CREATE TABLE sync_snapshot_cursors (
    token_hash VARCHAR(64) PRIMARY KEY CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    snapshot_id UUID NOT NULL REFERENCES sync_snapshots(id) ON DELETE CASCADE,
    after_ordinal INTEGER NOT NULL CHECK (after_ordinal BETWEEN 0 AND 100000)
);
CREATE INDEX idx_sync_snapshot_cursors_snapshot ON sync_snapshot_cursors(snapshot_id);
