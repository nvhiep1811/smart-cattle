-- Find abandoned diagnosis saves efficiently after their bounded R2 operation window.
CREATE INDEX idx_diagnosis_preview_stale_save
    ON diagnosis_previews(lease_expires_at,id)
    WHERE state='SAVING' AND storage_state='READY';
