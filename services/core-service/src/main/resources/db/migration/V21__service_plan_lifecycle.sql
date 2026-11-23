ALTER TABLE service_plans
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0,
    ADD CONSTRAINT ck_service_plan_version CHECK (version >= 0);

ALTER TABLE service_plan_audit_logs
    DROP CONSTRAINT IF EXISTS service_plan_audit_logs_action_check,
    ADD CONSTRAINT ck_service_plan_audit_action
        CHECK (action IN ('CREATE_DRAFT', 'UPDATE_DRAFT', 'CHANGE_STATUS'));
