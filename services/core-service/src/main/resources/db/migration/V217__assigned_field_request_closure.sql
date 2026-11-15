-- Owner reconciliation of an assigned request whose linked work was cancelled.
-- Preserve original assignment decision/actor/time and the task link; no movement is implied.
ALTER TABLE field_requests
    ADD COLUMN close_reason VARCHAR(500),
    ADD COLUMN closed_by UUID REFERENCES users(id),
    ADD COLUMN closed_at TIMESTAMPTZ,
    ADD CONSTRAINT ck_field_request_closure CHECK (
        (close_reason IS NULL AND closed_by IS NULL AND closed_at IS NULL)
        OR (close_reason IS NOT NULL AND length(btrim(close_reason)) > 0
            AND closed_by IS NOT NULL AND closed_at IS NOT NULL
            AND status='CANCELLED' AND decision='ASSIGN_TASK'
            AND work_task_id IS NOT NULL AND recorded_moved_at IS NULL)
    );
