-- P5 additive schema: shared 5-hour owner AI quota windows, operation allocation bridge (High 03),
-- and one-shot 20/10/0% threshold alert receipts.
-- Preserves V77 farm_ai_usage_buckets / farm_ai_operations (YYYY-MM:UUID) and 90-day tombstone retention purge.

CREATE TABLE owner_ai_quota_windows (
    id UUID PRIMARY KEY,
    owner_user_id UUID NOT NULL REFERENCES users(id),
    meter TEXT NOT NULL CHECK (meter IN ('AGENT', 'VISION')),
    window_start TIMESTAMPTZ NOT NULL,
    window_end TIMESTAMPTZ NOT NULL,
    used BIGINT NOT NULL DEFAULT 0 CHECK (used >= 0),
    reserved BIGINT NOT NULL DEFAULT 0 CHECK (reserved >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_owner_ai_window_interval CHECK (
        isfinite(window_start) AND isfinite(window_end) AND window_end > window_start
    ),
    CONSTRAINT uq_owner_ai_window_no_overlap EXCLUDE USING gist (
        owner_user_id smartcattle_extensions.gist_uuid_ops WITH =,
        meter smartcattle_extensions.gist_text_ops WITH =,
        tstzrange(window_start, window_end, '[)') WITH &&
    )
);

CREATE INDEX idx_owner_ai_windows_lookup
    ON owner_ai_quota_windows(owner_user_id, meter, window_end DESC);

-- High 03: operation_id uses ON DELETE SET NULL so 90-day tombstone purge of farm_ai_operations
-- is never blocked and never cascade-deletes quota/audit history, while recorded_operation_id stays immutable.
CREATE TABLE owner_ai_operation_allocations (
    id UUID PRIMARY KEY,
    recorded_operation_id UUID NOT NULL UNIQUE,
    operation_id UUID UNIQUE REFERENCES farm_ai_operations(id) ON DELETE SET NULL,
    owner_user_id UUID NOT NULL REFERENCES users(id),
    meter VARCHAR(10) NOT NULL CHECK (meter IN ('AGENT', 'VISION')),
    source VARCHAR(20) NOT NULL CHECK (source IN ('PLAN_WINDOW')),
    window_id UUID REFERENCES owner_ai_quota_windows(id) ON DELETE SET NULL,
    state VARCHAR(15) NOT NULL CHECK (state IN ('RESERVED', 'COMMITTED', 'RELEASED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    settled_at TIMESTAMPTZ,
    CONSTRAINT ck_owner_ai_alloc_source CHECK (
        state = 'RELEASED' OR (source = 'PLAN_WINDOW' AND window_id IS NOT NULL)
    )
);

CREATE INDEX idx_owner_ai_alloc_window ON owner_ai_operation_allocations(window_id)
    WHERE window_id IS NOT NULL;

CREATE TABLE owner_ai_quota_alert_receipts (
    owner_user_id UUID NOT NULL REFERENCES users(id),
    window_id UUID NOT NULL REFERENCES owner_ai_quota_windows(id) ON DELETE CASCADE,
    meter VARCHAR(10) NOT NULL CHECK (meter IN ('AGENT', 'VISION')),
    threshold_pct SMALLINT NOT NULL CHECK (threshold_pct IN (20, 10, 0)),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (owner_user_id, window_id, meter, threshold_pct)
);
