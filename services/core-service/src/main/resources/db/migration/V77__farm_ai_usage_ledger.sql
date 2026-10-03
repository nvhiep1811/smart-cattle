-- Additive accounting only: no grants, policy rewrites, backfill or existing-data reset.
CREATE TABLE farm_ai_usage_buckets (
    farm_id UUID NOT NULL REFERENCES farms(id),
    meter VARCHAR(10) NOT NULL CHECK (meter IN ('AGENT','VISION')),
    period_start TIMESTAMPTZ NOT NULL,
    period_end TIMESTAMPTZ NOT NULL,
    used BIGINT NOT NULL DEFAULT 0 CHECK (used >= 0),
    reserved BIGINT NOT NULL DEFAULT 0 CHECK (reserved >= 0),
    PRIMARY KEY (farm_id,meter,period_start),
    UNIQUE (farm_id,meter,period_start,period_end),
    CONSTRAINT ck_ai_bucket_utc_month CHECK (
        isfinite(period_start) AND isfinite(period_end)
        AND extract(year FROM period_start AT TIME ZONE 'UTC') BETWEEN 1 AND 9999
        AND period_start AT TIME ZONE 'UTC' = date_trunc('month',period_start AT TIME ZONE 'UTC')
        AND period_end AT TIME ZONE 'UTC' = (period_start AT TIME ZONE 'UTC') + INTERVAL '1 month'
    )
);

CREATE TABLE farm_ai_operations (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    actor_id UUID NOT NULL REFERENCES users(id),
    request_key VARCHAR(44) NOT NULL,
    kind VARCHAR(20) NOT NULL CHECK (kind IN ('AGENT_MESSAGE','AGENT_DRAFT','VISION_PREVIEW')),
    target_id UUID NOT NULL,
    fingerprint VARCHAR(64) NOT NULL CHECK (fingerprint ~ '^[a-f0-9]{64}$'),
    meter VARCHAR(10) NOT NULL,
    period_start TIMESTAMPTZ NOT NULL,
    period_end TIMESTAMPTZ NOT NULL,
    policy_state VARCHAR(20) NOT NULL,
    policy_limit BIGINT CHECK (policy_limit >= 0),
    policy_plan_id UUID REFERENCES service_plans(id),
    policy_revision BIGINT,
    policy_snapshot JSONB,
    purchased_coverage_end TIMESTAMPTZ,
    state VARCHAR(15) NOT NULL CHECK (state IN ('RESERVED','DISPATCHED','UNCERTAIN','SUCCEEDED','FAILED','ABANDONED')),
    attempt_fence UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    deadline TIMESTAMPTZ NOT NULL,
    dispatched_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    result_id UUID,
    result_draft_kind VARCHAR(20),
    safe_draft_message VARCHAR(2000),
    result_proposal_id UUID,
    error_code VARCHAR(80) CHECK (error_code ~ '^[A-Z][A-Z0-9_]{0,79}$'),
    UNIQUE (farm_id,actor_id,request_key),
    FOREIGN KEY (farm_id,meter,period_start,period_end)
        REFERENCES farm_ai_usage_buckets(farm_id,meter,period_start,period_end),
    CONSTRAINT ck_ai_operation_key CHECK (
        request_key ~ '^[0-9]{4}-[0-9]{2}:[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$'
        AND left(request_key,7) = to_char(period_start AT TIME ZONE 'UTC','YYYY-MM')
    ),
    CONSTRAINT ck_ai_operation_meter CHECK (
        (kind IN ('AGENT_MESSAGE','AGENT_DRAFT') AND meter='AGENT')
        OR (kind='VISION_PREVIEW' AND meter='VISION')
    ),
    CONSTRAINT ck_ai_operation_time CHECK (
        isfinite(created_at) AND isfinite(deadline)
        AND created_at >= period_start AND created_at < period_end
        AND deadline >= created_at + INTERVAL '1 minute' AND deadline <= created_at + INTERVAL '1 hour'
        AND (dispatched_at IS NULL OR dispatched_at >= created_at)
        AND (completed_at IS NULL OR completed_at >= created_at)
    ),
    CONSTRAINT ck_ai_operation_policy CHECK (
        (policy_state='EXPLICIT' AND policy_limit IS NOT NULL AND policy_snapshot IS NOT NULL
            AND policy_plan_id IS NOT NULL AND policy_revision IS NOT NULL AND policy_revision > 0
            AND subscription_entitlement_policy_valid(policy_snapshot)
            AND policy_snapshot->>'schemaVersion'='2'
            AND (policy_snapshot->'limits'->>CASE WHEN meter='AGENT' THEN 'aiAgentMonthly' ELSE 'aiVisionMonthly' END)::BIGINT = policy_limit)
        OR (policy_state='LEGACY_UNMETERED' AND policy_limit IS NULL
            AND purchased_coverage_end IS NOT NULL AND isfinite(purchased_coverage_end) AND purchased_coverage_end > created_at
            AND ((policy_snapshot IS NULL AND policy_plan_id IS NULL AND policy_revision IS NULL)
                OR (policy_snapshot IS NOT NULL AND policy_plan_id IS NOT NULL AND policy_revision IS NOT NULL
                    AND policy_revision > 0 AND subscription_entitlement_policy_valid(policy_snapshot)
                    AND policy_snapshot->>'schemaVersion'='1')))
        OR (policy_state='UNCONFIGURED' AND policy_limit IS NULL AND purchased_coverage_end IS NULL
            AND ((policy_snapshot IS NULL AND policy_plan_id IS NULL AND policy_revision IS NULL)
                OR (policy_snapshot IS NOT NULL AND policy_plan_id IS NOT NULL AND policy_revision IS NOT NULL
                    AND policy_revision > 0 AND subscription_entitlement_policy_valid(policy_snapshot)
                    AND policy_snapshot->>'schemaVersion'='1')))
    ),
    CONSTRAINT ck_ai_operation_outcome CHECK (
        (state='RESERVED' AND dispatched_at IS NULL AND completed_at IS NULL AND result_id IS NULL AND error_code IS NULL)
        OR (state IN ('DISPATCHED','UNCERTAIN') AND dispatched_at IS NOT NULL AND completed_at IS NULL AND result_id IS NULL)
        OR (state='SUCCEEDED' AND dispatched_at IS NOT NULL AND completed_at IS NOT NULL AND result_id IS NOT NULL AND error_code IS NULL)
        OR (state IN ('FAILED','ABANDONED') AND completed_at IS NOT NULL AND result_id IS NULL AND error_code IS NOT NULL)
    ),
    CONSTRAINT ck_ai_operation_result_kind CHECK (
        (kind IN ('AGENT_MESSAGE','VISION_PREVIEW') AND result_draft_kind IS NULL AND safe_draft_message IS NULL AND result_proposal_id IS NULL)
        OR (kind='AGENT_DRAFT' AND (
            (state<>'SUCCEEDED' AND result_draft_kind IS NULL AND safe_draft_message IS NULL AND result_proposal_id IS NULL)
            OR (state='SUCCEEDED' AND result_draft_kind IS NOT NULL AND result_draft_kind IN ('PROPOSAL','CLARIFICATION','UNSUPPORTED')
                AND safe_draft_message IS NOT NULL AND length(safe_draft_message) BETWEEN 1 AND 2000
                AND ((result_draft_kind='PROPOSAL' AND result_proposal_id IS NOT NULL)
                    OR (result_draft_kind<>'PROPOSAL' AND result_proposal_id IS NULL)))))
    )
);

CREATE INDEX idx_ai_operation_recovery ON farm_ai_operations(deadline,id)
    WHERE state IN ('RESERVED','DISPATCHED','UNCERTAIN');
CREATE INDEX idx_ai_operation_retention ON farm_ai_operations(period_end,id)
    WHERE state IN ('SUCCEEDED','FAILED','ABANDONED');
CREATE INDEX idx_ai_operation_bucket ON farm_ai_operations(farm_id,meter,period_start,state);
