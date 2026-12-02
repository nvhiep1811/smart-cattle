-- When handed-in work was done, apart from when the server heard of it. handed_in_at stays the server's receipt
-- time; done_at is the business time the work happened (the field app's press of "Nộp", corrected for the phone's
-- clock skew, else the server's time). Feed logs, moves, culls, stock receipts, treatments, dose withdrawal and
-- lateness follow done_at.
ALTER TABLE work_task_specs
    ADD COLUMN done_at TIMESTAMP,
    ADD COLUMN done_at_source VARCHAR(10) CHECK (done_at_source IN ('DEVICE', 'SERVER')),
    ADD COLUMN device_skew_ms BIGINT;

UPDATE work_task_specs SET done_at = handed_in_at, done_at_source = 'SERVER' WHERE handed_in_at IS NOT NULL;

ALTER TABLE work_task_specs ADD CONSTRAINT ck_work_task_specs_done_at
    CHECK ((done_at IS NULL) = (done_at_source IS NULL));

-- Work done in time whose hand-in only reached the server later (no signal) is excused from a lateness the overdue
-- scan wrote meanwhile.
ALTER TABLE work_task_specs DROP CONSTRAINT work_task_specs_late_excuse_reason_check;
ALTER TABLE work_task_specs ADD CONSTRAINT work_task_specs_late_excuse_reason_check
    CHECK (late_excuse_reason IN ('WEATHER','CALVING','EMERGENCY','EARLIER_WORK','OTHER','BUYER_LATE','OFFLINE_ON_TIME'));

-- When a step photo was taken, by the phone's clock corrected for its skew (null for photos sent before this).
ALTER TABLE work_task_evidence_files ADD COLUMN taken_at TIMESTAMP;
