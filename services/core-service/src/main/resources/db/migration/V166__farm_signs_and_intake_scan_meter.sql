-- Signs a farm adds to the list (from one a worker typed at an intake): picked like the built-in ones, a contagious one
-- pulling the cow out. And the AI skin scans of an intake are metered like a diagnosis preview (the vision meter).
CREATE TABLE farm_health_signs (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    code VARCHAR(40) NOT NULL CHECK (code ~ '^F_[A-F0-9]{8}$'),
    label VARCHAR(60) NOT NULL CHECK (length(trim(label)) > 0),
    contagious BOOLEAN NOT NULL DEFAULT false,
    created_by UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (farm_id, code)
);
CREATE UNIQUE INDEX uq_farm_health_signs_label ON farm_health_signs(farm_id, lower(label));

ALTER TABLE farm_ai_operations DROP CONSTRAINT farm_ai_operations_kind_check;
ALTER TABLE farm_ai_operations ADD CONSTRAINT farm_ai_operations_kind_check
    CHECK (kind IN ('AGENT_MESSAGE','AGENT_DRAFT','VISION_PREVIEW','INTAKE_SCAN'));
ALTER TABLE farm_ai_operations DROP CONSTRAINT ck_ai_operation_meter;
ALTER TABLE farm_ai_operations ADD CONSTRAINT ck_ai_operation_meter CHECK (
    (kind IN ('AGENT_MESSAGE','AGENT_DRAFT') AND meter='AGENT')
    OR (kind IN ('VISION_PREVIEW','INTAKE_SCAN') AND meter='VISION'));
ALTER TABLE farm_ai_operations DROP CONSTRAINT ck_ai_operation_result_kind;
ALTER TABLE farm_ai_operations ADD CONSTRAINT ck_ai_operation_result_kind CHECK (
    (kind IN ('AGENT_MESSAGE','VISION_PREVIEW','INTAKE_SCAN') AND result_draft_kind IS NULL AND safe_draft_message IS NULL AND result_proposal_id IS NULL)
    OR (kind='AGENT_DRAFT' AND (
        (state<>'SUCCEEDED' AND result_draft_kind IS NULL AND safe_draft_message IS NULL AND result_proposal_id IS NULL)
        OR (state='SUCCEEDED' AND result_draft_kind IS NOT NULL AND result_draft_kind IN ('PROPOSAL','CLARIFICATION','UNSUPPORTED')
            AND safe_draft_message IS NOT NULL AND length(safe_draft_message) BETWEEN 1 AND 2000
            AND ((result_draft_kind='PROPOSAL' AND result_proposal_id IS NOT NULL)
                OR (result_draft_kind<>'PROPOSAL' AND result_proposal_id IS NULL)))))
);
