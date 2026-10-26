CREATE TABLE farm_status_audit_logs (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    actor_id UUID NOT NULL REFERENCES users(id),
    from_status VARCHAR(20) NOT NULL CHECK (from_status IN ('ACTIVE', 'SUSPENDED')),
    to_status VARCHAR(20) NOT NULL CHECK (to_status IN ('ACTIVE', 'SUSPENDED')),
    from_version BIGINT NOT NULL CHECK (from_version >= 0),
    to_version BIGINT NOT NULL,
    reason VARCHAR(500) NOT NULL CHECK (length(btrim(reason)) > 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (from_status <> to_status),
    CHECK (to_version = from_version + 1),
    UNIQUE (farm_id, to_version)
);
CREATE INDEX idx_farm_status_audit_history ON farm_status_audit_logs(farm_id, created_at, id);
