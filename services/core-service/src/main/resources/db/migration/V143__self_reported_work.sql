-- Work a field worker did on their own and sends for review ("Làm rồi gửi duyệt"): the review log marks it.
ALTER TABLE work_task_review_events DROP CONSTRAINT work_task_review_events_event_check;
ALTER TABLE work_task_review_events ADD CONSTRAINT work_task_review_events_event_check
    CHECK (event IN ('HAND_IN', 'AUTO_ACCEPT', 'ACCEPT', 'ACCEPT_ANYWAY', 'RETURN', 'BLOCKED', 'SELF_REPORT'));
