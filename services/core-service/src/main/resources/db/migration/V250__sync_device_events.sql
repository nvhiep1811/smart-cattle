CREATE TABLE sync_device_events (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id) ON DELETE CASCADE,
    farm_membership_id UUID NOT NULL REFERENCES farm_memberships(id) ON DELETE CASCADE,
    device_id UUID NOT NULL REFERENCES sync_devices(id) ON DELETE CASCADE,
    event_kind VARCHAR(24) NOT NULL CHECK (event_kind IN (
        'INITIAL_SYNC',
        'APP_OPEN',
        'ONLINE_RECOVERY',
        'OUTBOX_FLUSH',
        'MANUAL_REFRESH'
    )),
    platform VARCHAR(16) NOT NULL CHECK (platform IN ('ANDROID', 'IOS')),
    app_version VARCHAR(64) NOT NULL CHECK (length(btrim(app_version)) > 0),
    items_sent INTEGER NOT NULL DEFAULT 0 CHECK (items_sent >= 0 AND items_sent <= 500),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX ix_sync_device_events_member_time
    ON sync_device_events (farm_id, farm_membership_id, occurred_at DESC);

CREATE INDEX ix_sync_device_events_retention
    ON sync_device_events (farm_id, occurred_at);
