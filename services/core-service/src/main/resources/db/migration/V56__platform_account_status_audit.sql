CREATE TABLE user_status_audit_logs (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id),
    actor_id UUID NOT NULL REFERENCES users(id),
    from_enabled BOOLEAN NOT NULL,
    to_enabled BOOLEAN NOT NULL,
    from_version BIGINT NOT NULL CHECK (from_version >= 0),
    to_version BIGINT NOT NULL,
    reason VARCHAR(500) NOT NULL CHECK (length(btrim(reason)) > 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CHECK (from_enabled <> to_enabled),
    CHECK (to_version = from_version + 1)
);
CREATE INDEX idx_user_status_audit_target_time ON user_status_audit_logs(user_id, created_at DESC, id);
CREATE INDEX idx_user_status_audit_actor_time ON user_status_audit_logs(actor_id, created_at DESC, id);
