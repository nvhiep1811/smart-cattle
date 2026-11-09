ALTER TABLE support_ticket_audit_logs
    DROP CONSTRAINT support_ticket_audit_action,
    ADD CONSTRAINT support_ticket_audit_action CHECK (
        action IN ('CREATE','REPLY','ASSIGN','CHANGE_STATUS','UPDATE_CLASSIFICATION'));
