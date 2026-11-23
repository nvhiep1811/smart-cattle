-- Sổ bệnh: one health case per cow while it is open. Reports (health_records), treatments and AI scans of the cow
-- attach to its open case; the owner moves the case (watch, treat, close) and every decision is in the case's events.
-- A cow's health state is read from its open case (none open: healthy); it is not stored on the cow.
CREATE TABLE health_cases (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    cattle_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL CHECK (status IN ('SUSPECTED', 'MONITORING', 'TREATING', 'REVIEW', 'CLOSED')),
    outcome VARCHAR(20) CHECK (outcome IN ('RECOVERED', 'NOT_SICK', 'DIED', 'CULLED')),
    severity VARCHAR(20) CHECK (severity IN ('MILD', 'MODERATE', 'SEVERE')),
    source VARCHAR(20) NOT NULL CHECK (source IN ('WORKER', 'OWNER', 'AI', 'TEMPERATURE', 'LEGACY')),
    diagnosis VARCHAR(200),
    opened_by UUID REFERENCES users(id),
    opened_at TIMESTAMP NOT NULL,
    decide_by TIMESTAMP,
    closed_by UUID REFERENCES users(id),
    closed_at TIMESTAMP,
    close_note VARCHAR(1000),
    withdrawal_until DATE,
    relapse_count INTEGER NOT NULL DEFAULT 0 CHECK (relapse_count >= 0),
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY (farm_id, cattle_id) REFERENCES cattle(farm_id, id),
    UNIQUE (farm_id, id),
    CHECK ((status = 'CLOSED') = (closed_at IS NOT NULL)),
    -- Cases closed when the book was introduced have no recorded outcome.
    CHECK (status = 'CLOSED' OR outcome IS NULL)
);
CREATE UNIQUE INDEX uq_health_case_open ON health_cases(farm_id, cattle_id) WHERE status <> 'CLOSED';
CREATE INDEX idx_health_cases_farm_status ON health_cases(farm_id, status, opened_at DESC);

-- What happened to a case besides records: opened, reopened, the owner's decisions, closing.
CREATE TABLE health_case_events (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    case_id UUID NOT NULL,
    kind VARCHAR(20) NOT NULL CHECK (kind IN ('OPENED', 'REOPENED', 'WATCH', 'TREAT', 'REVIEW', 'RECOVERED', 'NOT_SICK',
        'DIED', 'CULLED', 'DIAGNOSIS')),
    actor_id UUID REFERENCES users(id),
    at TIMESTAMP NOT NULL,
    note VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY (farm_id, case_id) REFERENCES health_cases(farm_id, id) ON DELETE CASCADE
);
CREATE INDEX idx_health_case_events_case ON health_case_events(case_id, at);

ALTER TABLE health_records ADD COLUMN case_id UUID REFERENCES health_cases(id);
ALTER TABLE treatment_records ADD COLUMN case_id UUID REFERENCES health_cases(id);
ALTER TABLE diagnosis_records ADD COLUMN case_id UUID REFERENCES health_cases(id);
CREATE INDEX idx_health_records_case ON health_records(case_id) WHERE case_id IS NOT NULL;
CREATE INDEX idx_treatment_records_case ON treatment_records(case_id) WHERE case_id IS NOT NULL;
CREATE INDEX idx_diagnosis_records_case ON diagnosis_records(case_id) WHERE case_id IS NOT NULL;

-- Existing records: one case per cow that has active health records. A cow under an open treatment is TREATING; one
-- reported in the last 14 days and never decided is SUSPECTED; anything older is closed without an outcome.
WITH cows AS (
    SELECT h.farm_id, h.cattle_id, min(h.observed_at) AS first_at, max(h.observed_at) AS last_at,
        (array_agg(h.severity ORDER BY CASE h.severity WHEN 'SEVERE' THEN 3 WHEN 'MODERATE' THEN 2 ELSE 1 END DESC))[1] AS severity,
        EXISTS (SELECT 1 FROM treatment_records t WHERE t.farm_id = h.farm_id AND t.cattle_id = h.cattle_id
            AND t.record_status = 'ACTIVE' AND t.ended_at IS NULL) AS treating
    FROM health_records h
    JOIN cattle c ON c.farm_id = h.farm_id AND c.id = h.cattle_id AND c.deleted_at IS NULL
    WHERE h.record_status = 'ACTIVE'
    GROUP BY h.farm_id, h.cattle_id
), states AS (
    SELECT cows.*, CASE WHEN treating THEN 'TREATING'
        WHEN last_at >= (now() AT TIME ZONE 'Asia/Ho_Chi_Minh') - INTERVAL '14 days' THEN 'SUSPECTED'
        ELSE 'CLOSED' END AS status
    FROM cows
)
INSERT INTO health_cases(id, farm_id, cattle_id, status, severity, source, opened_at, closed_at, close_note)
SELECT gen_random_uuid(), farm_id, cattle_id, status, severity, 'LEGACY', first_at,
    CASE WHEN status = 'CLOSED' THEN last_at END,
    CASE WHEN status = 'CLOSED' THEN 'Ghi trước khi có sổ bệnh' END
FROM states;

UPDATE health_records h SET case_id = c.id FROM health_cases c
WHERE c.farm_id = h.farm_id AND c.cattle_id = h.cattle_id AND c.source = 'LEGACY';
UPDATE treatment_records t SET case_id = c.id FROM health_cases c
WHERE c.farm_id = t.farm_id AND c.cattle_id = t.cattle_id AND c.source = 'LEGACY';
INSERT INTO health_case_events(id, farm_id, case_id, kind, at, note)
SELECT gen_random_uuid(), farm_id, id, 'OPENED', opened_at, 'Ghi trước khi có sổ bệnh' FROM health_cases WHERE source = 'LEGACY';
