-- Nullable snapshot keeps existing inbox and assignment notifications unchanged.
ALTER TABLE notifications ADD COLUMN reminder_scheduled_at TIMESTAMP;
ALTER TABLE notifications ADD CONSTRAINT ck_work_reminder_snapshot CHECK (
    reminder_scheduled_at IS NULL OR
    (type='SCHEDULE' AND farm_id IS NOT NULL AND related_resource_type IS NOT NULL
      AND related_resource_type='WORK_TASK' AND related_resource_id IS NOT NULL)
);
CREATE UNIQUE INDEX uq_work_reminder_recipient_time
    ON notifications(farm_id,recipient_user_id,related_resource_id,reminder_scheduled_at)
    WHERE reminder_scheduled_at IS NOT NULL;
CREATE INDEX idx_work_task_reminder_window ON work_tasks(farm_id,scheduled_at)
    WHERE status='PLANNED';
