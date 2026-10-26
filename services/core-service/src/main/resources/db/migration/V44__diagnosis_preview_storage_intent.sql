ALTER TABLE diagnosis_previews
    ADD COLUMN storage_state VARCHAR(20) NOT NULL DEFAULT 'READY',
    ADD COLUMN storage_lease_expires_at TIMESTAMPTZ,
    ADD COLUMN next_cleanup_at TIMESTAMPTZ,
    ADD COLUMN cleanup_attempt_count INTEGER NOT NULL DEFAULT 0;

UPDATE diagnosis_previews
SET next_cleanup_at = expires_at
WHERE next_cleanup_at IS NULL;

ALTER TABLE diagnosis_previews
    ALTER COLUMN next_cleanup_at SET NOT NULL,
    ADD CONSTRAINT ck_diagnosis_preview_storage_state
        CHECK (storage_state IN ('UPLOADING','READY','CLEANUP_PENDING')),
    ADD CONSTRAINT ck_diagnosis_preview_storage_cleanup_attempts
        CHECK (cleanup_attempt_count >= 0),
    ADD CONSTRAINT ck_diagnosis_preview_storage_lifecycle
        CHECK (
            (storage_state = 'UPLOADING'
                AND storage_lease_expires_at IS NOT NULL
                AND storage_lease_expires_at > created_at
                AND next_cleanup_at = storage_lease_expires_at
                AND state <> 'SAVED')
            OR (storage_state = 'READY'
                AND storage_lease_expires_at IS NULL
                AND next_cleanup_at = expires_at)
            OR (storage_state = 'CLEANUP_PENDING'
                AND storage_lease_expires_at IS NULL
                AND state <> 'SAVED')
        );

CREATE INDEX idx_diagnosis_preview_storage_cleanup
    ON diagnosis_previews(next_cleanup_at,id)
    WHERE state IN ('PENDING_SAVE','EXPIRED')
      AND storage_state IN ('UPLOADING','READY','CLEANUP_PENDING');
