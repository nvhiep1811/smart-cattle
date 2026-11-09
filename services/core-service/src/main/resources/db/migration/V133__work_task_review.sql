-- The owner's review of handed-in work. A task with a spec is handed in by its assignee (evidence then locks) and
-- waits as SUBMITTED until the owner accepts it (the task completes at the hand-in time) or returns it with a reason
-- (RETURNED: the assignee adds what was missing and hands it in again). Auto-reviewed tasks are accepted on hand-in.
-- The work task's own status stays IN_PROGRESS until acceptance, so time plans and clients keep their meaning.
ALTER TABLE work_task_specs
    ADD COLUMN review_state VARCHAR(12) NOT NULL DEFAULT 'OPEN'
        CHECK (review_state IN ('OPEN', 'SUBMITTED', 'RETURNED', 'ACCEPTED')),
    ADD COLUMN handed_in_by UUID REFERENCES users(id) ON DELETE SET NULL,
    ADD COLUMN handed_in_at TIMESTAMP,
    ADD COLUMN decision VARCHAR(16) CHECK (decision IN ('ACCEPT', 'ACCEPT_ANYWAY', 'RETURN')),
    ADD COLUMN decision_note VARCHAR(500),
    ADD COLUMN decided_by UUID REFERENCES users(id) ON DELETE SET NULL,
    ADD COLUMN decided_at TIMESTAMPTZ,
    ADD COLUMN redo_due_at TIMESTAMP;

CREATE INDEX idx_work_task_specs_review ON work_task_specs (farm_id, review_state)
    WHERE review_state IN ('SUBMITTED', 'RETURNED');

-- Every hand-in and decision, with the evidence as it was handed in, so a return never loses what was turned in.
CREATE TABLE work_task_review_events (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    work_task_id UUID NOT NULL,
    event VARCHAR(16) NOT NULL CHECK (event IN ('HAND_IN', 'AUTO_ACCEPT', 'ACCEPT', 'ACCEPT_ANYWAY', 'RETURN')),
    actor_id UUID REFERENCES users(id) ON DELETE SET NULL,
    note VARCHAR(500),
    submitted JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY (farm_id, work_task_id) REFERENCES work_tasks(farm_id, id) ON DELETE CASCADE
);

CREATE INDEX idx_work_task_review_events_task ON work_task_review_events (farm_id, work_task_id, created_at);
