-- A known conflicted window remains visible without pretending a reservation exists.
ALTER TABLE work_tasks DROP CONSTRAINT ck_work_task_timing_snapshot;
ALTER TABLE work_tasks ADD CONSTRAINT ck_work_task_timing_snapshot CHECK (
    (planned_starts_at IS NULL AND planned_ends_at IS NULL AND time_slot_id IS NULL
        AND timing_state IN ('UNSCHEDULED','REPLAN_REQUIRED'))
    OR (planned_starts_at IS NOT NULL AND planned_ends_at IS NOT NULL
        AND isfinite(planned_starts_at) AND isfinite(planned_ends_at)
        AND planned_ends_at>planned_starts_at AND planned_ends_at<=planned_starts_at+interval '24 hours'
        AND (time_slot_id IS NOT NULL OR (timing_state='REPLAN_REQUIRED' AND time_plan_version IS NOT NULL)))
);
ALTER TABLE notifications ADD COLUMN work_time_event_key VARCHAR(160);
CREATE UNIQUE INDEX uq_work_time_replan_notice
    ON notifications(farm_id,recipient_user_id,work_time_event_key)
    WHERE work_time_event_key IS NOT NULL;
