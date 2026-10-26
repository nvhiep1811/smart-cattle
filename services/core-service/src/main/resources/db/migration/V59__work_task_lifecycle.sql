-- UC27/28: additive lifecycle metadata; preserve existing source IDs and tenant FKs.
ALTER TABLE work_tasks
    ADD COLUMN title VARCHAR(200),
    ADD COLUMN description VARCHAR(2000),
    ADD COLUMN due_at TIMESTAMP,
    ADD COLUMN priority VARCHAR(10),
    ADD COLUMN progress_percent INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN progress_note VARCHAR(2000),
    ADD COLUMN result VARCHAR(2000),
    ADD COLUMN cancellation_reason VARCHAR(1000),
    ADD COLUMN started_at TIMESTAMP,
    ADD COLUMN completed_at TIMESTAMP,
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN source_type VARCHAR(20) GENERATED ALWAYS AS (
        CASE WHEN feeding_schedule_id IS NOT NULL THEN 'FEEDING'
             WHEN care_schedule_id IS NOT NULL THEN 'CARE'
             WHEN vaccination_schedule_id IS NOT NULL THEN 'VACCINATION'
             ELSE 'STANDALONE' END
    ) STORED;

-- No fabricated historical completion timestamp or result.
UPDATE work_tasks SET progress_percent=100 WHERE status='COMPLETED';
ALTER TABLE work_tasks DROP CONSTRAINT work_tasks_status_check;
ALTER TABLE work_tasks DROP CONSTRAINT ck_work_exact_source;
ALTER TABLE work_tasks
    ADD CONSTRAINT ck_work_status CHECK (status IN ('PLANNED','IN_PROGRESS','COMPLETED','CANCELLED')),
    ADD CONSTRAINT ck_work_source CHECK (
        (num_nonnulls(feeding_schedule_id,care_schedule_id,vaccination_schedule_id)=0
         AND title IS NOT NULL AND length(trim(title))>0 AND due_at IS NOT NULL AND priority IS NOT NULL)
        OR
        (num_nonnulls(feeding_schedule_id,care_schedule_id,vaccination_schedule_id)=1
         AND title IS NULL AND description IS NULL AND due_at IS NULL AND priority IS NULL)
    ),
    ADD CONSTRAINT ck_work_priority CHECK (priority IN ('LOW','NORMAL','HIGH','URGENT')),
    ADD CONSTRAINT ck_work_due CHECK (due_at>=scheduled_at),
    ADD CONSTRAINT ck_work_version CHECK (version>=0),
    ADD CONSTRAINT ck_work_progress CHECK (
        (status='COMPLETED' AND progress_percent=100)
        OR (status<>'COMPLETED' AND progress_percent BETWEEN 0 AND 99)
    ),
    ADD CONSTRAINT ck_work_text_trim CHECK (
        (title IS NULL OR title=trim(title)) AND (description IS NULL OR description=trim(description))
        AND (progress_note IS NULL OR progress_note=trim(progress_note))
        AND (result IS NULL OR result=trim(result))
        AND (cancellation_reason IS NULL OR cancellation_reason=trim(cancellation_reason))
    );

DROP INDEX idx_work_task_reminder_window;
CREATE INDEX idx_work_task_reminder_window ON work_tasks(farm_id,scheduled_at)
    WHERE status IN ('PLANNED','IN_PROGRESS');

-- Structured before/after metadata includes bounded 2000-character notes.
-- Preserve complete farm-local audit evidence rather than truncating it to 2000.
ALTER TABLE operations_audit_logs ALTER COLUMN detail TYPE TEXT;
