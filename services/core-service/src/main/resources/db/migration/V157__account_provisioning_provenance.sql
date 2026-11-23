-- Activation is not mailbox ownership. Keep identity provenance independent of farm deletion/history.
CREATE TABLE account_provisioning_origins (
    user_id UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    source VARCHAR(30) NOT NULL CHECK (source IN ('REGISTRATION','WORKER_INVITATION')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

INSERT INTO account_provisioning_origins(user_id,source)
    SELECT DISTINCT user_id,'REGISTRATION' FROM account_mailbox_proofs WHERE provenance='REGISTRATION';
INSERT INTO account_provisioning_origins(user_id,source)
    SELECT DISTINCT user_id,'WORKER_INVITATION' FROM farm_worker_invitations
    ON CONFLICT(user_id) DO NOTHING;

-- Backfill only a consumed EMAIL invitation with a retained, matching delivery recipient.
-- Redacted/missing outbox evidence and CODE activation never prove the current mailbox.
INSERT INTO account_mailbox_proofs(user_id,normalized_email,provenance,verified_at)
    SELECT DISTINCT ON (u.id) u.id,lower(btrim(u.email)),'WORKER_EMAIL',i.updated_at
    FROM farm_worker_invitations i JOIN users u ON u.id=i.user_id
    JOIN email_outbox e ON e.idempotency_key=i.email_key
    WHERE i.channel='EMAIL' AND i.status='ACCEPTED' AND u.enabled=true AND u.email IS NOT NULL
      AND e.template_id='WORKER_INVITATION' AND lower(btrim(e.recipient))=lower(btrim(u.email))
    ORDER BY u.id,i.updated_at DESC
    ON CONFLICT(user_id,normalized_email) DO NOTHING;

CREATE FUNCTION protect_account_provisioning_origin() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF ROW(NEW.user_id,NEW.source,NEW.created_at) IS DISTINCT FROM ROW(OLD.user_id,OLD.source,OLD.created_at) THEN
        RAISE EXCEPTION 'Account provisioning origin is immutable';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_account_provisioning_origin BEFORE UPDATE ON account_provisioning_origins
    FOR EACH ROW EXECUTE FUNCTION protect_account_provisioning_origin();
