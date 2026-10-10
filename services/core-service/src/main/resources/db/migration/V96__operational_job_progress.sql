-- Only four aggregate rows, with no tenant IDs, object keys or message content.
CREATE TABLE operational_job_progress (
    job varchar(40) PRIMARY KEY CHECK (job IN
        ('EMAIL','DIAGNOSIS_ORPHAN_CLEANUP','DIAGNOSIS_PREVIEW_CLEANUP','ATTACHMENTS')),
    last_success_at timestamptz NOT NULL
);
CREATE FUNCTION record_operational_job_success() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO operational_job_progress(job,last_success_at) VALUES (TG_ARGV[0],clock_timestamp())
    ON CONFLICT (job) DO UPDATE SET last_success_at=greatest(
        operational_job_progress.last_success_at,EXCLUDED.last_success_at);
    RETURN NULL;
END;
$$;
-- These record committed state changes, not merely a poll that returned or swallowed an error.
CREATE TRIGGER email_job_success AFTER UPDATE ON email_outbox
    FOR EACH ROW WHEN (NEW.status='SENT' AND OLD.status IS DISTINCT FROM NEW.status)
    EXECUTE FUNCTION record_operational_job_success('EMAIL');
CREATE TRIGGER orphan_cleanup_success AFTER DELETE ON diagnosis_image_cleanup_tasks
    FOR EACH ROW EXECUTE FUNCTION record_operational_job_success('DIAGNOSIS_ORPHAN_CLEANUP');
CREATE TRIGGER preview_cleanup_success AFTER DELETE ON diagnosis_previews
    FOR EACH ROW WHEN (OLD.storage_state='CLEANUP_PENDING' AND OLD.state<>'SAVED')
    EXECUTE FUNCTION record_operational_job_success('DIAGNOSIS_PREVIEW_CLEANUP');
CREATE TRIGGER attachment_job_success AFTER UPDATE ON attachments
    FOR EACH ROW WHEN (NEW.state IN ('READY','DELETED') AND OLD.state IS DISTINCT FROM NEW.state)
    EXECUTE FUNCTION record_operational_job_success('ATTACHMENTS');
