ALTER TABLE support_ticket_audit_logs
    DROP CONSTRAINT support_ticket_audit_action,
    ADD CONSTRAINT support_ticket_audit_action CHECK (
        action IN ('CREATE','REPLY','ASSIGN','CHANGE_STATUS','UPDATE_CLASSIFICATION','AUTO_CLOSE')),
    -- The auto-close job is the only actor-less action.
    ADD CONSTRAINT support_ticket_audit_system_actor CHECK ((action = 'AUTO_CLOSE') = (actor_id IS NULL));
