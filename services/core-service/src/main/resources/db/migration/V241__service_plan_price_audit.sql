-- UC38: repricing a service plan is audited like the other catalogue changes.
ALTER TABLE service_plan_audit_logs
    DROP CONSTRAINT IF EXISTS ck_service_plan_audit_action,
    ADD CONSTRAINT ck_service_plan_audit_action
        CHECK (action IN ('CREATE_DRAFT','UPDATE_DRAFT','CHANGE_STATUS','UPDATE_POLICY','RENAME','UPDATE_PRICE'));
