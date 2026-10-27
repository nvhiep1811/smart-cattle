-- Forward-only addition: V30/V32 retain their original, already-applied checksums.
-- IF NOT EXISTS also preserves fields on the known short-lived platform-admin schema.
-- Its differing V30/V32 history still requires an explicit operator reconciliation;
-- this migration does not repair history or disable validation.
ALTER TABLE support_tickets
    ADD COLUMN IF NOT EXISTS resolved_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS closed_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS close_reason VARCHAR(20),
    ADD COLUMN IF NOT EXISTS rating SMALLINT,
    ADD COLUMN IF NOT EXISTS rating_comment VARCHAR(1000);

ALTER TABLE support_tickets
    DROP CONSTRAINT IF EXISTS support_tickets_close_reason_check,
    DROP CONSTRAINT IF EXISTS support_tickets_rating_check,
    DROP CONSTRAINT IF EXISTS support_tickets_close_pair,
    DROP CONSTRAINT IF EXISTS support_tickets_rating_on_accept,
    DROP CONSTRAINT IF EXISTS support_tickets_comment_needs_rating,
    ADD CONSTRAINT support_tickets_close_reason_check CHECK (close_reason IN ('MEMBER_ACCEPTED','AUTO','ADMIN')),
    ADD CONSTRAINT support_tickets_rating_check CHECK (rating BETWEEN 1 AND 5),
    ADD CONSTRAINT support_tickets_close_pair CHECK ((closed_at IS NULL) = (close_reason IS NULL)),
    ADD CONSTRAINT support_tickets_rating_on_accept CHECK (rating IS NULL OR close_reason IS NOT DISTINCT FROM 'MEMBER_ACCEPTED'),
    ADD CONSTRAINT support_tickets_comment_needs_rating CHECK (rating_comment IS NULL OR rating IS NOT NULL);

-- Historical resolution/close times are unknown: retain NULL rather than starting
-- an invented auto-close deadline or changing existing ticket/audit contents.
CREATE INDEX IF NOT EXISTS idx_support_tickets_auto_close
    ON support_tickets(resolved_at) WHERE status='RESOLVED';

ALTER TABLE support_ticket_audit_logs
    ALTER COLUMN actor_id DROP NOT NULL,
    DROP CONSTRAINT support_ticket_audit_action,
    DROP CONSTRAINT IF EXISTS support_ticket_audit_system_actor,
    ADD CONSTRAINT support_ticket_audit_action CHECK (
        action IN ('CREATE','REPLY','ASSIGN','CHANGE_STATUS','UPDATE_CLASSIFICATION','AUTO_CLOSE')),
    ADD CONSTRAINT support_ticket_audit_system_actor CHECK ((action='AUTO_CLOSE') = (actor_id IS NULL));
