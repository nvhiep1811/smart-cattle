-- A cow that recovered (or was not sick) in an isolation barn goes back by a work task: the owner names the barn,
-- the worker who walks it back hands the task in, and only then is the cow moved (design: luồng làm việc, mục 10).
-- The target barn of a "move" task; the cow is the case's.
ALTER TABLE work_task_specs ADD COLUMN to_barn_id UUID REFERENCES barns(id) ON DELETE SET NULL;
ALTER TABLE work_task_specs ADD CONSTRAINT ck_work_task_spec_move_target CHECK (to_barn_id IS NULL OR task_type = 'move');

-- The case's log keeps the hand-out and the move: RETURN (given to someone), RETURNED (back in its barn).
ALTER TABLE health_case_events DROP CONSTRAINT health_case_events_kind_check;
ALTER TABLE health_case_events ADD CONSTRAINT health_case_events_kind_check CHECK (kind IN ('OPENED', 'REOPENED', 'WATCH',
    'TREAT', 'REVIEW', 'RECOVERED', 'NOT_SICK', 'DIED', 'CULLED', 'DIAGNOSIS', 'SEPARATED', 'RETURN', 'RETURNED'));
