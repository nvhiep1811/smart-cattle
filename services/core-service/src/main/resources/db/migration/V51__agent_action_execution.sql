ALTER TABLE agent_action_proposals
    DROP CONSTRAINT agent_action_proposals_execution_status_check;

ALTER TABLE agent_action_proposals
    ADD COLUMN result_resource_id UUID,
    ADD COLUMN executed_at TIMESTAMPTZ,
    ADD CONSTRAINT agent_action_proposals_execution_status_check
        CHECK (execution_status IN ('NOT_EXECUTED', 'SUCCEEDED', 'EXPIRED')),
    ADD CONSTRAINT agent_action_execution_result_ck
        CHECK (
            (execution_status = 'SUCCEEDED' AND result_resource_id IS NOT NULL AND executed_at IS NOT NULL)
            OR (execution_status <> 'SUCCEEDED' AND result_resource_id IS NULL AND executed_at IS NULL)
        );

ALTER TABLE agent_action_proposal_events
    DROP CONSTRAINT agent_action_proposal_events_event_type_check;

ALTER TABLE agent_action_proposal_events
    ALTER COLUMN event_type TYPE VARCHAR(16),
    ADD COLUMN failure_code VARCHAR(64),
    ADD COLUMN event_seq BIGINT GENERATED ALWAYS AS IDENTITY,
    ADD CONSTRAINT agent_action_proposal_events_event_type_check
        CHECK (event_type IN ('CREATE', 'CONFIRM', 'REJECT', 'EXPIRE',
                             'EXEC_OK', 'EXEC_FAIL', 'EXEC_EXPIRE')),
    ADD CONSTRAINT agent_action_failure_code_ck
        CHECK (
            (event_type = 'EXEC_FAIL' AND failure_code IS NOT NULL)
            OR (event_type <> 'EXEC_FAIL' AND failure_code IS NULL)
        );

CREATE UNIQUE INDEX idx_agent_proposal_event_seq
    ON agent_action_proposal_events(proposal_id, event_seq DESC);
