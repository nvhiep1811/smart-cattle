-- Source schedules use explicit whole-minute durations. Standalone windows retain exact microseconds.
-- Keep V100 unchanged; test installations have already applied its checksum.
ALTER TABLE work_time_plans
    ADD COLUMN standalone_starts_at TIMESTAMP,
    ADD COLUMN standalone_ends_at TIMESTAMP,
    ADD CONSTRAINT ck_work_time_standalone_window CHECK (
        (standalone_starts_at IS NULL AND standalone_ends_at IS NULL)
        OR (work_task_id IS NOT NULL AND standalone_starts_at IS NOT NULL AND standalone_ends_at IS NOT NULL
            AND first_date IS NULL AND last_date IS NULL AND start_time IS NULL AND duration_minutes IS NULL AND daily IS NULL
            AND execution_round_id IS NULL AND isfinite(standalone_starts_at) AND isfinite(standalone_ends_at)
            AND standalone_ends_at>standalone_starts_at AND standalone_ends_at<=standalone_starts_at+interval '24 hours'
            AND effective_from=standalone_starts_at::date)
    );
