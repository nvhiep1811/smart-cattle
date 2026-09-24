CREATE TABLE diagnosis_image_cleanup_tasks (
    object_key VARCHAR(256) PRIMARY KEY,
    created_at TIMESTAMPTZ NOT NULL,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    attempt_count INTEGER NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    CONSTRAINT ck_diagnosis_image_cleanup_temporary_key CHECK (
        object_key ~ '^farms/[0-9a-f-]{36}/diagnosis-previews/[0-9a-f-]{36}/[0-9a-f]{64}\.(png|jpg)$'
    )
);

CREATE INDEX idx_diagnosis_image_cleanup_due
    ON diagnosis_image_cleanup_tasks(next_attempt_at, created_at);
