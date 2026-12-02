-- The Super Admin directory log as one indexed, append-mostly table, written by triggers in the same transaction as
-- the business change (so it can never miss or invent an event) and backfilled from the tables it summarises.
-- Accounts: ACCOUNT_CREATED becomes ACCOUNT_REGISTERED (signed up themselves) or ACCOUNT_PROVISIONED (made by a farm
-- owner) once its provenance is written. Farms: FARM_CREATED carries its founder (the farm's first owner membership,
-- whose own join is not logged twice). Members: joins, leaves, returns and role changes from farm_membership_events.
CREATE TABLE platform_events (
    kind VARCHAR(24) NOT NULL CHECK (kind IN (
        'ACCOUNT_CREATED', 'ACCOUNT_REGISTERED', 'ACCOUNT_PROVISIONED', 'ACCOUNT_LOCKED', 'ACCOUNT_UNLOCKED',
        'FARM_CREATED', 'MEMBER_JOINED', 'MEMBER_LEFT', 'MEMBER_REJOINED', 'ROLE_CHANGED',
        'FARM_SUSPENDED', 'FARM_REACTIVATED', 'PLAN_PAID')),
    -- The row the event comes from (user, farm, membership event, audit log or settlement).
    source_id UUID NOT NULL,
    at TIMESTAMPTZ NOT NULL,
    user_id UUID,
    farm_id UUID,
    actor_id UUID,
    reason VARCHAR(500),
    detail VARCHAR(150),
    amount BIGINT,
    PRIMARY KEY (kind, source_id)
);

CREATE INDEX ix_platform_events_at ON platform_events (at DESC, kind, source_id);
CREATE INDEX ix_platform_events_user ON platform_events (user_id, at DESC) WHERE user_id IS NOT NULL;
CREATE INDEX ix_platform_events_farm ON platform_events (farm_id, at DESC) WHERE farm_id IS NOT NULL;
CREATE INDEX ix_platform_events_kind ON platform_events (kind, at DESC);

CREATE FUNCTION platform_event_account_created() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.platform_role IS NULL THEN
        INSERT INTO platform_events(kind, source_id, at, user_id)
        VALUES ('ACCOUNT_CREATED', NEW.id, NEW.created_at, NEW.id) ON CONFLICT DO NOTHING;
    END IF;
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_platform_event_account_created AFTER INSERT ON users
    FOR EACH ROW EXECUTE FUNCTION platform_event_account_created();

CREATE FUNCTION platform_event_account_origin() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE platform_events
    SET kind = CASE WHEN NEW.source = 'REGISTRATION' THEN 'ACCOUNT_REGISTERED' ELSE 'ACCOUNT_PROVISIONED' END
    WHERE kind = 'ACCOUNT_CREATED' AND source_id = NEW.user_id;
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_platform_event_account_origin AFTER INSERT ON account_provisioning_origins
    FOR EACH ROW EXECUTE FUNCTION platform_event_account_origin();

CREATE FUNCTION platform_event_farm_created() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO platform_events(kind, source_id, at, farm_id)
    VALUES ('FARM_CREATED', NEW.id, NEW.created_at, NEW.id) ON CONFLICT DO NOTHING;
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_platform_event_farm_created AFTER INSERT ON farms
    FOR EACH ROW EXECUTE FUNCTION platform_event_farm_created();

CREATE FUNCTION platform_event_membership() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.approximate THEN
        RETURN NULL;
    END IF;
    IF NEW.kind = 'JOINED' AND NEW.farm_role = 'FARM_OWNER' THEN
        -- The farm's first owner is its founder: fill FARM_CREATED instead of logging a separate join.
        UPDATE platform_events SET user_id = NEW.user_id
        WHERE kind = 'FARM_CREATED' AND source_id = NEW.farm_id AND user_id IS NULL;
        IF FOUND THEN
            RETURN NULL;
        END IF;
    END IF;
    INSERT INTO platform_events(kind, source_id, at, user_id, farm_id, detail)
    VALUES (CASE NEW.kind WHEN 'JOINED' THEN 'MEMBER_JOINED' WHEN 'LEFT' THEN 'MEMBER_LEFT'
                          WHEN 'REJOINED' THEN 'MEMBER_REJOINED' ELSE 'ROLE_CHANGED' END,
            NEW.id, NEW.at, NEW.user_id, NEW.farm_id, NEW.farm_role)
    ON CONFLICT DO NOTHING;
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_platform_event_membership AFTER INSERT ON farm_membership_events
    FOR EACH ROW EXECUTE FUNCTION platform_event_membership();

CREATE FUNCTION platform_event_account_status() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO platform_events(kind, source_id, at, user_id, actor_id, reason)
    VALUES (CASE WHEN NEW.to_enabled THEN 'ACCOUNT_UNLOCKED' ELSE 'ACCOUNT_LOCKED' END,
            NEW.id, NEW.created_at, NEW.user_id, NEW.actor_id, left(NEW.reason, 500))
    ON CONFLICT DO NOTHING;
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_platform_event_account_status AFTER INSERT ON user_status_audit_logs
    FOR EACH ROW EXECUTE FUNCTION platform_event_account_status();

CREATE FUNCTION platform_event_farm_status() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO platform_events(kind, source_id, at, farm_id, actor_id, reason)
    VALUES (CASE WHEN NEW.to_status = 'SUSPENDED' THEN 'FARM_SUSPENDED' ELSE 'FARM_REACTIVATED' END,
            NEW.id, NEW.created_at, NEW.farm_id, NEW.actor_id, NEW.reason)
    ON CONFLICT DO NOTHING;
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_platform_event_farm_status AFTER INSERT ON farm_status_audit_logs
    FOR EACH ROW EXECUTE FUNCTION platform_event_farm_status();

CREATE FUNCTION platform_event_plan_paid() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.status = 'APPLIED' AND NEW.applied_at IS NOT NULL THEN
        INSERT INTO platform_events(kind, source_id, at, user_id, farm_id, detail, amount)
        SELECT 'PLAN_PAID', NEW.id, NEW.applied_at, o.actor_id, NEW.farm_id, left(p.name, 150), NEW.paid_amount
        FROM subscription_orders o LEFT JOIN service_plans p ON p.id = o.plan_id
        WHERE o.id = NEW.subscription_order_id
        ON CONFLICT DO NOTHING;
    END IF;
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_platform_event_plan_paid AFTER INSERT OR UPDATE OF status, applied_at
    ON subscription_payment_settlements
    FOR EACH ROW EXECUTE FUNCTION platform_event_plan_paid();

-- Backfill ---------------------------------------------------------------------------------------------------------
INSERT INTO platform_events(kind, source_id, at, user_id)
SELECT CASE o.source WHEN 'REGISTRATION' THEN 'ACCOUNT_REGISTERED'
                     WHEN 'WORKER_INVITATION' THEN 'ACCOUNT_PROVISIONED' ELSE 'ACCOUNT_CREATED' END,
       u.id, u.created_at, u.id
FROM users u LEFT JOIN account_provisioning_origins o ON o.user_id = u.id
WHERE u.platform_role IS NULL;

WITH founders AS (
    SELECT DISTINCT ON (farm_id) id AS membership_id, farm_id, user_id
    FROM farm_memberships WHERE farm_role = 'FARM_OWNER'
    ORDER BY farm_id, created_at ASC, id ASC)
INSERT INTO platform_events(kind, source_id, at, user_id, farm_id)
SELECT 'FARM_CREATED', f.id, f.created_at, fo.user_id, f.id
FROM farms f LEFT JOIN founders fo ON fo.farm_id = f.id;

WITH founders AS (
    SELECT DISTINCT ON (farm_id) id AS membership_id
    FROM farm_memberships WHERE farm_role = 'FARM_OWNER'
    ORDER BY farm_id, created_at ASC, id ASC)
INSERT INTO platform_events(kind, source_id, at, user_id, farm_id, detail)
SELECT CASE e.kind WHEN 'JOINED' THEN 'MEMBER_JOINED' WHEN 'LEFT' THEN 'MEMBER_LEFT'
                   WHEN 'REJOINED' THEN 'MEMBER_REJOINED' ELSE 'ROLE_CHANGED' END,
       e.id, e.at, e.user_id, e.farm_id, e.farm_role
FROM farm_membership_events e
WHERE NOT e.approximate
  AND NOT (e.kind = 'JOINED' AND e.membership_id IN (SELECT membership_id FROM founders));

INSERT INTO platform_events(kind, source_id, at, user_id, actor_id, reason)
SELECT CASE WHEN to_enabled THEN 'ACCOUNT_UNLOCKED' ELSE 'ACCOUNT_LOCKED' END, id, created_at, user_id, actor_id,
       reason
FROM user_status_audit_logs;

INSERT INTO platform_events(kind, source_id, at, farm_id, actor_id, reason)
SELECT CASE WHEN to_status = 'SUSPENDED' THEN 'FARM_SUSPENDED' ELSE 'FARM_REACTIVATED' END, id, created_at,
       farm_id, actor_id, reason
FROM farm_status_audit_logs;

INSERT INTO platform_events(kind, source_id, at, user_id, farm_id, detail, amount)
SELECT 'PLAN_PAID', s.id, s.applied_at, o.actor_id, s.farm_id, left(p.name, 150), s.paid_amount
FROM subscription_payment_settlements s
JOIN subscription_orders o ON o.id = s.subscription_order_id
LEFT JOIN service_plans p ON p.id = o.plan_id
WHERE s.status = 'APPLIED' AND s.applied_at IS NOT NULL;
