-- Delivery-only retention. Inbox, business records, audits and occurrence keys stay intact.
ALTER TABLE notification_events ADD COLUMN payload_redacted_at TIMESTAMPTZ;
CREATE INDEX idx_notification_event_retention ON notification_events(expires_at,id)
    WHERE payload_redacted_at IS NULL;

-- Do not relax protect_notification_event_identity: email bindings also use that function.
CREATE FUNCTION protect_notification_event_retention() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW IS NOT DISTINCT FROM OLD THEN RETURN NEW; END IF;
    IF OLD.payload_redacted_at IS NULL AND NEW.payload_redacted_at IS NOT NULL
        AND NEW.payload_redacted_at >= greatest(OLD.created_at,OLD.expires_at) + INTERVAL '30 days'
        AND NEW.event_params='{}'::jsonb
        AND (to_jsonb(NEW) - ARRAY['event_params','payload_redacted_at'])
            IS NOT DISTINCT FROM (to_jsonb(OLD) - ARRAY['event_params','payload_redacted_at']) THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'Notification event is immutable except one-way terminal payload retention';
END;
$$;
DROP TRIGGER trg_notification_event_identity ON notification_events;
CREATE TRIGGER trg_notification_event_identity BEFORE UPDATE ON notification_events
    FOR EACH ROW EXECUTE FUNCTION protect_notification_event_retention();

ALTER TABLE notification_push_tickets ADD COLUMN provider_receipt_fingerprint BYTEA;
ALTER TABLE notification_push_tickets ADD COLUMN receipt_redacted_at TIMESTAMPTZ;
UPDATE notification_push_tickets
    SET provider_receipt_fingerprint=sha256(convert_to(provider_receipt_id,'UTF8'));
ALTER TABLE notification_push_tickets ALTER COLUMN provider_receipt_fingerprint SET NOT NULL;
ALTER TABLE notification_push_tickets ALTER COLUMN provider_receipt_id DROP NOT NULL;
ALTER TABLE notification_push_tickets ADD CONSTRAINT ck_notification_receipt_material CHECK (
    octet_length(provider_receipt_fingerprint)=32 AND
    ((provider_receipt_id IS NOT NULL AND receipt_redacted_at IS NULL
        AND provider_receipt_fingerprint=sha256(convert_to(provider_receipt_id,'UTF8')))
     OR (provider_receipt_id IS NULL AND receipt_redacted_at IS NOT NULL
        AND state NOT IN ('PENDING','LEASED') AND lease_token IS NULL AND lease_until IS NULL)));
CREATE UNIQUE INDEX uq_notification_receipt_fingerprint ON notification_push_tickets(provider_receipt_fingerprint);
CREATE INDEX idx_notification_receipt_retention ON notification_push_tickets(receipt_deadline,id)
    WHERE receipt_redacted_at IS NULL;

-- Retain the fingerprint after erasure. Existing ticket writers need no plaintext copy or API change.
CREATE FUNCTION protect_notification_receipt_material() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='INSERT' THEN
        IF NEW.provider_receipt_id IS NULL OR NEW.receipt_redacted_at IS NOT NULL THEN
            RAISE EXCEPTION 'New receipt requires provider material';
        END IF;
        NEW.provider_receipt_fingerprint=sha256(convert_to(NEW.provider_receipt_id,'UTF8'));
        RETURN NEW;
    END IF;
    IF NEW.id IS DISTINCT FROM OLD.id OR NEW.push_delivery_id IS DISTINCT FROM OLD.push_delivery_id
        OR NEW.send_sequence IS DISTINCT FROM OLD.send_sequence
        OR NEW.provider_receipt_fingerprint IS DISTINCT FROM OLD.provider_receipt_fingerprint
        OR NEW.handed_off_at IS DISTINCT FROM OLD.handed_off_at
        OR NEW.receipt_deadline IS DISTINCT FROM OLD.receipt_deadline THEN
        RAISE EXCEPTION 'Receipt identity is immutable';
    END IF;
    IF NEW.provider_receipt_id IS DISTINCT FROM OLD.provider_receipt_id
        OR NEW.receipt_redacted_at IS DISTINCT FROM OLD.receipt_redacted_at THEN
        IF OLD.provider_receipt_id IS NULL OR NEW.provider_receipt_id IS NOT NULL
            OR OLD.receipt_redacted_at IS NOT NULL OR NEW.receipt_redacted_at IS NULL
            OR NEW.state IN ('PENDING','LEASED')
            OR (OLD.state IN ('PENDING','LEASED') AND NEW.receipt_redacted_at<OLD.receipt_deadline)
            OR (OLD.state='LEASED' AND OLD.lease_until>NEW.receipt_redacted_at) THEN
            RAISE EXCEPTION 'Receipt material permits only terminal one-way redaction';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_notification_receipt_material BEFORE INSERT OR UPDATE ON notification_push_tickets
    FOR EACH ROW EXECUTE FUNCTION protect_notification_receipt_material();
