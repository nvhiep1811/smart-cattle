-- One immutable attempt per intent for v1. A retry never creates another writer/key.
CREATE UNIQUE INDEX uq_attachment_single_attempt ON attachment_upload_attempts(attachment_id);
ALTER TABLE attachments ADD COLUMN io_token UUID;
ALTER TABLE attachments ADD COLUMN io_lease_until TIMESTAMPTZ;
ALTER TABLE attachments ADD COLUMN next_io_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP;
ALTER TABLE attachments ADD COLUMN io_failures INTEGER NOT NULL DEFAULT 0 CHECK (io_failures>=0);
ALTER TABLE attachments ADD COLUMN io_reason VARCHAR(32);
CREATE INDEX idx_attachment_io_due ON attachments(next_io_at,id)
    WHERE state IN ('UPLOADING','DELETE_PENDING','PENDING_UPLOAD','QUARANTINED','READY','REJECTED','EXPIRED','CANCELLED');
ALTER TABLE attachment_upload_attempts ADD CONSTRAINT ck_attachment_closed_writer
    CHECK (writer_closed_at IS NULL OR status IN ('STORED','FENCED','DELETED'));
