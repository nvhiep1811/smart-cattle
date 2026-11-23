-- New occurrences only: never derive external delivery from historical inbox rows.
CREATE TABLE notification_events (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    recipient_user_id UUID NOT NULL REFERENCES users(id),
    recipient_membership_id UUID NOT NULL,
    recipient_membership_version BIGINT NOT NULL CHECK (recipient_membership_version>=0),
    recipient_token_version BIGINT NOT NULL CHECK (recipient_token_version>=0),
    recipient_authentication_cutoff BIGINT NOT NULL CHECK (recipient_authentication_cutoff>=0),
    type VARCHAR(30) NOT NULL CHECK (type IN ('SCHEDULE','HEALTH','WORK','SYSTEM')),
    event_code VARCHAR(64) NOT NULL,
    related_resource_type VARCHAR(50) NOT NULL,
    related_resource_id UUID NOT NULL,
    occurrence_revision VARCHAR(200) NOT NULL CHECK (length(btrim(occurrence_revision))>0),
    actor_user_id UUID REFERENCES users(id),
    event_params JSONB NOT NULL CHECK (jsonb_typeof(event_params)='object'),
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL CHECK (expires_at>created_at),
    UNIQUE(id,farm_id),
    UNIQUE(farm_id,recipient_membership_id,event_code,related_resource_id,occurrence_revision),
    FOREIGN KEY(recipient_membership_id,farm_id,recipient_user_id) REFERENCES farm_memberships(id,farm_id,user_id)
);
CREATE INDEX idx_notification_event_expiry ON notification_events(expires_at);

CREATE TABLE notification_deliveries (
    id UUID PRIMARY KEY,
    event_id UUID NOT NULL,
    farm_id UUID NOT NULL,
    channel VARCHAR(10) NOT NULL CHECK (channel IN ('PUSH','EMAIL')),
    state VARCHAR(40) NOT NULL CHECK (state IN ('PENDING','LEASED','HANDED_OFF','RECEIPT_OK','FAILED','EXPIRED','CANCELLED','SKIPPED_NO_VERIFIED_EMAIL')),
    attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts>=0),
    lease_token UUID,
    lease_until TIMESTAMPTZ,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    UNIQUE(event_id,channel),
    FOREIGN KEY(event_id,farm_id) REFERENCES notification_events(id,farm_id),
    CHECK ((lease_token IS NULL)=(lease_until IS NULL))
);
CREATE INDEX idx_notification_delivery_pending ON notification_deliveries(next_attempt_at,id) WHERE state='PENDING';

ALTER TABLE notifications ADD COLUMN source_event_id UUID UNIQUE REFERENCES notification_events(id);

CREATE FUNCTION protect_notification_event_identity() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW IS DISTINCT FROM OLD THEN RAISE EXCEPTION 'Notification event is immutable'; END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_notification_event_identity BEFORE UPDATE ON notification_events
    FOR EACH ROW EXECUTE FUNCTION protect_notification_event_identity();
