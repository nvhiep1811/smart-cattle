ALTER TABLE service_plans
    ADD COLUMN formula JSONB,
    ADD COLUMN formula_revision BIGINT NOT NULL DEFAULT 0,
    ADD CONSTRAINT ck_service_plan_formula_object CHECK (formula IS NULL OR jsonb_typeof(formula) = 'object'),
    ADD CONSTRAINT ck_service_plan_formula_revision CHECK (formula_revision >= 0);

ALTER TABLE service_plan_audit_logs
    DROP CONSTRAINT ck_service_plan_audit_action,
    ADD CONSTRAINT ck_service_plan_audit_action
        CHECK (action IN ('CREATE_DRAFT','UPDATE_DRAFT','CHANGE_STATUS','UPDATE_POLICY','RENAME','UPDATE_PRICE','UPDATE_FORMULA'));
