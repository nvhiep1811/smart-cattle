-- Preserve deduplication after erasing terminal message content. JSONB canonicalizes key order.
CREATE FUNCTION email_payload_fingerprint(recipient text, template text, locale text, variables jsonb, expiry timestamptz)
RETURNS text LANGUAGE sql IMMUTABLE AS $$
    SELECT encode(sha256(convert_to(jsonb_build_array(recipient, template, locale, variables,
        extract(epoch FROM expiry))::text, 'UTF8')), 'hex')
$$;

ALTER TABLE email_outbox ADD COLUMN payload_fingerprint text,
    ADD COLUMN payload_redacted_at timestamptz;
UPDATE email_outbox SET payload_fingerprint=email_payload_fingerprint(
    recipient, template_id, locale, plain_variables, expires_at);
ALTER TABLE email_outbox ALTER COLUMN payload_fingerprint SET NOT NULL;

CREATE FUNCTION initialize_email_fingerprint() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    NEW.payload_fingerprint := email_payload_fingerprint(NEW.recipient, NEW.template_id,
        NEW.locale, NEW.plain_variables, NEW.expires_at);
    RETURN NEW;
END;
$$;
CREATE TRIGGER email_fingerprint_insert BEFORE INSERT ON email_outbox
    FOR EACH ROW EXECUTE FUNCTION initialize_email_fingerprint();
CREATE INDEX email_outbox_retention_idx ON email_outbox(updated_at, id)
    WHERE status IN ('SENT','DEAD','CANCELED') AND payload_redacted_at IS NULL;

ALTER TABLE cattle_command_receipts ADD COLUMN response_redacted_at timestamptz;
CREATE INDEX cattle_receipt_retention_idx ON cattle_command_receipts(created_at)
    WHERE response_redacted_at IS NULL;
