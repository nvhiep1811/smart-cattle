CREATE TABLE service_plan_audit_logs (
    id UUID PRIMARY KEY,
    plan_id UUID NOT NULL REFERENCES service_plans(id),
    actor_id UUID NOT NULL REFERENCES users(id),
    action VARCHAR(40) NOT NULL CHECK (action IN ('CREATE_DRAFT')),
    detail JSONB NOT NULL CHECK (jsonb_typeof(detail) = 'object'),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_service_plan_audit_plan ON service_plan_audit_logs(plan_id, created_at, id);
