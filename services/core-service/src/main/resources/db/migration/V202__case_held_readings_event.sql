-- "Cập nhật thông số" showing any sign of illness opens (or joins) the cow's case the moment it is handed in, waiting for
-- the owner, before anything enters the cow's record: the case keeps a READINGS event saying what was seen.
ALTER TABLE health_case_events DROP CONSTRAINT health_case_events_kind_check;
ALTER TABLE health_case_events ADD CONSTRAINT health_case_events_kind_check CHECK (kind IN ('OPENED', 'REOPENED', 'WATCH',
    'TREAT', 'REVIEW', 'RECOVERED', 'NOT_SICK', 'DIED', 'CULLED', 'DIAGNOSIS', 'SEPARATED', 'RETURN', 'RETURNED',
    'CULL', 'EXITED', 'READINGS'));
