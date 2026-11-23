-- A report's picked signs and how it was triaged (PULL out now, WATCH, NOTE), and whether the reporter separated the
-- cow at once: MOVED to an isolation barn, or IN_PLACE (pen corner, tied apart) when isolation is full or far.
ALTER TABLE health_records ADD COLUMN signs TEXT[];
ALTER TABLE health_records ADD COLUMN triage VARCHAR(10) CHECK (triage IN ('PULL', 'WATCH', 'NOTE'));
ALTER TABLE health_records ADD COLUMN separated VARCHAR(10) CHECK (separated IN ('MOVED', 'IN_PLACE'));

-- A case with a contagious sign; a cow separated where it stands still has to go to isolation.
ALTER TABLE health_cases ADD COLUMN contagious BOOLEAN NOT NULL DEFAULT false;
ALTER TABLE health_cases ADD COLUMN separated_in_place BOOLEAN NOT NULL DEFAULT false;

ALTER TABLE health_case_events DROP CONSTRAINT health_case_events_kind_check;
ALTER TABLE health_case_events ADD CONSTRAINT health_case_events_kind_check CHECK (kind IN ('OPENED', 'REOPENED', 'WATCH',
    'TREAT', 'REVIEW', 'RECOVERED', 'NOT_SICK', 'DIED', 'CULLED', 'DIAGNOSIS', 'SEPARATED'));
