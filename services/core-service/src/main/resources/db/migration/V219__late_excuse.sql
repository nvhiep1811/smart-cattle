-- The owner excuses a work's lateness, with why (design: Luồng làm việc được giao, mục 07, rule 4): a storm, a cow
-- calving, an emergency, earlier work that ran long, or another reason written down. Its late points are given back
-- (a LATE_EXCUSED line reversing the charge) and the late scan leaves it alone. Once per work, never changed.
ALTER TABLE work_task_specs
    ADD COLUMN late_excuse_reason VARCHAR(16)
        CHECK (late_excuse_reason IN ('WEATHER','CALVING','EMERGENCY','EARLIER_WORK','OTHER')),
    ADD COLUMN late_excuse_note VARCHAR(300),
    ADD COLUMN late_excused_by UUID,
    ADD COLUMN late_excused_at TIMESTAMPTZ,
    ADD CONSTRAINT work_task_specs_late_excuse CHECK ((late_excuse_reason IS NULL) = (late_excused_at IS NULL)
        AND (late_excuse_reason IS DISTINCT FROM 'OTHER' OR late_excuse_note IS NOT NULL));

ALTER TABLE worker_points DROP CONSTRAINT worker_points_kind_check;
ALTER TABLE worker_points ADD CONSTRAINT worker_points_kind_check CHECK (kind IN ('READINGS_OK','URGENT_CONFIRMED',
    'RECHECK_CONFIRMED','HELD_WRONG','HELD_REVERSED','LATE_URGENT','LATE_NORMAL','LATE_EXCUSED'));
