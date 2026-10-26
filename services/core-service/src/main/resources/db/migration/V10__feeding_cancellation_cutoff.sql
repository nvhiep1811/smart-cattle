-- Business-time cutoff, not an audit timestamp. Existing cancelled schedules
-- remain NULL: updated_at is not reliable evidence of when cancellation occurred.
ALTER TABLE feeding_schedules ADD COLUMN cancellation_effective_at timestamp;
ALTER TABLE feeding_schedules ADD CONSTRAINT ck_feeding_cancellation_cutoff
    CHECK (cancellation_effective_at IS NULL OR status = 'CANCELLED');
