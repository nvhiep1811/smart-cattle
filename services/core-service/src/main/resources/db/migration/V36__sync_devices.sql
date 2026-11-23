CREATE TABLE sync_devices (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id),
    farm_membership_id UUID NOT NULL REFERENCES farm_memberships(id),
    installation_id UUID NOT NULL,
    platform VARCHAR(16) NOT NULL CHECK (platform IN ('ANDROID', 'IOS')),
    app_version VARCHAR(64) NOT NULL CHECK (length(btrim(app_version)) > 0),
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'REVOKED')),
    last_sync_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (user_id, farm_membership_id, installation_id)
);
