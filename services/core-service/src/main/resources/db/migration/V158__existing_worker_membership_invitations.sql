-- Existing-account employment consent is separate from first-password account activation.
ALTER TABLE farm_memberships ADD CONSTRAINT uq_membership_farm_user_binding UNIQUE(id,farm_id,user_id);

CREATE TABLE farm_membership_invitations (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    inviter_user_id UUID NOT NULL REFERENCES users(id),
    inviter_membership_id UUID NOT NULL,
    inviter_token_version BIGINT NOT NULL CHECK (inviter_token_version>=0),
    inviter_authentication_generation BIGINT NOT NULL CHECK (inviter_authentication_generation>=0),
    inviter_membership_version BIGINT NOT NULL CHECK (inviter_membership_version>=0),
    target_user_id UUID REFERENCES users(id),
    target_email VARCHAR(150),
    channel VARCHAR(10) NOT NULL CHECK (channel IN ('EMAIL','CODE')),
    intent VARCHAR(10) NOT NULL CHECK (intent IN ('JOIN','REHIRE')),
    rehire_membership_id UUID,
    expected_membership_version BIGINT CHECK (expected_membership_version>=0),
    reason VARCHAR(500),
    employment_details JSONB NOT NULL CHECK (jsonb_typeof(employment_details)='object'),
    token_hash CHAR(64) NOT NULL UNIQUE CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    email_key VARCHAR(200) NOT NULL UNIQUE,
    expires_at TIMESTAMPTZ NOT NULL,
    status VARCHAR(12) NOT NULL CHECK (status IN ('PENDING','ACCEPTED','REVOKED','EXPIRED','DECLINED')),
    accepted_membership_id UUID,
    request_key VARCHAR(128) NOT NULL,
    request_hash CHAR(64) NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    UNIQUE(farm_id,inviter_user_id,request_key),
    FOREIGN KEY(inviter_membership_id,farm_id,inviter_user_id)
        REFERENCES farm_memberships(id,farm_id,user_id),
    FOREIGN KEY(rehire_membership_id,farm_id,target_user_id)
        REFERENCES farm_memberships(id,farm_id,user_id),
    FOREIGN KEY(accepted_membership_id,farm_id,target_user_id)
        REFERENCES farm_memberships(id,farm_id,user_id),
    CHECK (expires_at>created_at),
    CHECK (channel<>'EMAIL' OR target_user_id IS NULL OR target_email IS NOT NULL),
    CHECK ((intent='JOIN' AND rehire_membership_id IS NULL AND expected_membership_version IS NULL AND reason IS NULL)
        OR (intent='REHIRE' AND rehire_membership_id IS NOT NULL AND expected_membership_version IS NOT NULL
            AND reason IS NOT NULL AND length(btrim(reason)) BETWEEN 1 AND 500)),
    CHECK ((status='ACCEPTED')=(accepted_membership_id IS NOT NULL)),
    CHECK (status<>'ACCEPTED' OR target_user_id IS NOT NULL)
);
CREATE UNIQUE INDEX membership_invitation_pending_target_idx
    ON farm_membership_invitations(farm_id,target_user_id) WHERE status='PENDING' AND target_user_id IS NOT NULL;
CREATE INDEX membership_invitation_inbox_idx ON farm_membership_invitations(target_user_id,expires_at) WHERE status='PENDING';
CREATE INDEX membership_invitation_expiry_idx ON farm_membership_invitations(expires_at) WHERE status='PENDING';

CREATE FUNCTION protect_membership_invitation_binding() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF ROW(NEW.id,NEW.farm_id,NEW.inviter_user_id,NEW.inviter_membership_id,NEW.inviter_token_version,
           NEW.inviter_authentication_generation,NEW.inviter_membership_version,NEW.target_user_id,NEW.target_email,
           NEW.channel,NEW.intent,NEW.rehire_membership_id,NEW.expected_membership_version,NEW.reason,
           NEW.employment_details,NEW.token_hash,NEW.email_key,NEW.expires_at,NEW.request_key,NEW.request_hash,NEW.created_at)
       IS DISTINCT FROM
       ROW(OLD.id,OLD.farm_id,OLD.inviter_user_id,OLD.inviter_membership_id,OLD.inviter_token_version,
           OLD.inviter_authentication_generation,OLD.inviter_membership_version,OLD.target_user_id,OLD.target_email,
           OLD.channel,OLD.intent,OLD.rehire_membership_id,OLD.expected_membership_version,OLD.reason,
           OLD.employment_details,OLD.token_hash,OLD.email_key,OLD.expires_at,OLD.request_key,OLD.request_hash,OLD.created_at)
       OR (OLD.status<>'PENDING' AND ROW(NEW.status,NEW.accepted_membership_id,NEW.updated_at)
            IS DISTINCT FROM ROW(OLD.status,OLD.accepted_membership_id,OLD.updated_at)) THEN
        RAISE EXCEPTION 'Membership invitation binding is immutable';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_membership_invitation_binding BEFORE UPDATE ON farm_membership_invitations
    FOR EACH ROW EXECUTE FUNCTION protect_membership_invitation_binding();
