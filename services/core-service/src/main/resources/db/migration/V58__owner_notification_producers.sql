-- Add source-schedule reminders without changing existing WORK_TASK snapshots.
ALTER TABLE notifications DROP CONSTRAINT ck_work_reminder_snapshot;
ALTER TABLE notifications ADD CONSTRAINT ck_work_reminder_snapshot CHECK (
    reminder_scheduled_at IS NULL OR
    (type='SCHEDULE' AND farm_id IS NOT NULL AND related_resource_type IS NOT NULL
      AND related_resource_type IN ('WORK_TASK','FEEDING_SCHEDULE','CARE_SCHEDULE','VACCINATION_SCHEDULE')
      AND related_resource_id IS NOT NULL)
);

CREATE UNIQUE INDEX uq_health_notification_recipient_record
    ON notifications(farm_id,recipient_user_id,related_resource_id)
    WHERE type='HEALTH' AND related_resource_type='HEALTH_RECORD';

CREATE INDEX idx_unassigned_care_reminder ON care_schedules(farm_id,scheduled_at)
    WHERE assigned_membership_id IS NULL AND status IN ('PLANNED','IN_PROGRESS');
CREATE INDEX idx_unassigned_feeding_reminder ON feeding_schedules(farm_id,start_date,end_date)
    WHERE assigned_membership_id IS NULL AND status IN ('PLANNED','IN_PROGRESS');
CREATE INDEX idx_unassigned_vaccination_reminder ON vaccination_schedules(farm_id,scheduled_date)
    WHERE assigned_membership_id IS NULL AND status IN ('PLANNED','IN_PROGRESS');
