-- Membership history: every join, leave, return and role change of a farm membership, appended by a trigger so
-- every write path (registration, invitations, worker management, farm creation, raw SQL) is covered. The state of a
-- membership at time T is its last event at or before T; the Super Admin network replay and per-day roles read it.
CREATE TABLE farm_membership_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    membership_id UUID NOT NULL REFERENCES farm_memberships(id) ON DELETE CASCADE,
    farm_id UUID NOT NULL,
    user_id UUID NOT NULL,
    kind VARCHAR(16) NOT NULL CHECK (kind IN ('JOINED', 'LEFT', 'REJOINED', 'ROLE_CHANGED')),
    -- The membership's role and status after the event.
    farm_role VARCHAR(30) NOT NULL,
    status VARCHAR(20) NOT NULL,
    at TIMESTAMPTZ NOT NULL,
    -- Backfilled leaves whose real time was never recorded carry the migration time and this flag.
    approximate BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE INDEX ix_membership_events_membership ON farm_membership_events (membership_id, at DESC);
CREATE INDEX ix_membership_events_user ON farm_membership_events (user_id, at);
CREATE INDEX ix_membership_events_farm ON farm_membership_events (farm_id, at);

CREATE FUNCTION record_farm_membership_event() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        INSERT INTO farm_membership_events(membership_id, farm_id, user_id, kind, farm_role, status, at)
        VALUES (NEW.id, NEW.farm_id, NEW.user_id, 'JOINED', NEW.farm_role, NEW.status, NEW.created_at);
    ELSIF NEW.status IS DISTINCT FROM OLD.status OR NEW.farm_role IS DISTINCT FROM OLD.farm_role THEN
        INSERT INTO farm_membership_events(membership_id, farm_id, user_id, kind, farm_role, status, at)
        VALUES (NEW.id, NEW.farm_id, NEW.user_id,
                CASE WHEN NEW.status IS DISTINCT FROM OLD.status
                     THEN CASE WHEN NEW.status = 'ACTIVE' THEN 'REJOINED' ELSE 'LEFT' END
                     ELSE 'ROLE_CHANGED' END,
                NEW.farm_role, NEW.status, clock_timestamp());
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER trg_farm_membership_events
    AFTER INSERT OR UPDATE OF status, farm_role ON farm_memberships
    FOR EACH ROW EXECUTE FUNCTION record_farm_membership_event();

-- Backfill: every existing membership joined active when it was created. One no longer active left on its worker
-- profile's left_on (end of that day, Vietnam time) when the owner recorded it; otherwise at an unknown time,
-- recorded as now and flagged approximate.
INSERT INTO farm_membership_events(membership_id, farm_id, user_id, kind, farm_role, status, at)
SELECT id, farm_id, user_id, 'JOINED', farm_role, 'ACTIVE', created_at FROM farm_memberships;

INSERT INTO farm_membership_events(membership_id, farm_id, user_id, kind, farm_role, status, at, approximate)
SELECT m.id, m.farm_id, m.user_id, 'LEFT', m.farm_role, m.status,
       CASE WHEN p.left_on IS NOT NULL
            THEN greatest(m.created_at,
                          ((p.left_on + 1)::timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh') - INTERVAL '1 second')
            ELSE greatest(clock_timestamp(), m.created_at) END,
       p.left_on IS NULL
FROM farm_memberships m
LEFT JOIN farm_worker_profiles p ON p.membership_id = m.id
WHERE m.status <> 'ACTIVE';
