-- The assignee can say why a task cannot be done (missing supplies, the animals are not there, broken equipment, other).
-- The owner is told and decides (hand it to someone else, move it, cancel it); handing the task in clears the report.
ALTER TABLE work_task_specs
    ADD COLUMN blocked_reason VARCHAR(20) CHECK (blocked_reason IN ('MISSING_SUPPLY', 'NO_CATTLE', 'EQUIPMENT', 'OTHER')),
    ADD COLUMN blocked_note VARCHAR(500),
    ADD COLUMN blocked_at TIMESTAMPTZ;

ALTER TABLE work_task_review_events DROP CONSTRAINT work_task_review_events_event_check;
ALTER TABLE work_task_review_events ADD CONSTRAINT work_task_review_events_event_check
    CHECK (event IN ('HAND_IN', 'AUTO_ACCEPT', 'ACCEPT', 'ACCEPT_ANYWAY', 'RETURN', 'BLOCKED'));
