-- A culled case is followed through: the owner hands out the culling (CULL), and the cow leaves the farm only when
-- that work is accepted (EXITED). Earlier kinds unchanged.
ALTER TABLE health_case_events DROP CONSTRAINT health_case_events_kind_check;
ALTER TABLE health_case_events ADD CONSTRAINT health_case_events_kind_check CHECK (kind IN ('OPENED', 'REOPENED', 'WATCH',
    'TREAT', 'REVIEW', 'RECOVERED', 'NOT_SICK', 'DIED', 'CULLED', 'DIAGNOSIS', 'SEPARATED', 'RETURN', 'RETURNED',
    'CULL', 'EXITED'));
