-- Award +1 point (capped at 3/worker/day in application service) when a farm owner accepts
-- a worker's self-reported "Việc khác" (taskType = 'other').
ALTER TABLE worker_points DROP CONSTRAINT worker_points_kind_check;
ALTER TABLE worker_points ADD CONSTRAINT worker_points_kind_check CHECK (kind IN (
    'READINGS_OK',
    'URGENT_CONFIRMED',
    'RECHECK_CONFIRMED',
    'HELD_WRONG',
    'HELD_REVERSED',
    'LATE_URGENT',
    'LATE_NORMAL',
    'LATE_EXCUSED',
    'OTHER_WORK_OK'
));
