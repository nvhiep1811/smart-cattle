-- Feeding schedules may target a production batch as well as a barn.
-- Additively widen the target-kind allowlist without changing the applied V61 checksum.
ALTER TABLE agent_action_proposals
    DROP CONSTRAINT agent_action_proposals_target_kind_check,
    ADD CONSTRAINT agent_action_proposals_target_kind_check
        CHECK (target_kind IN ('FARM', 'BARN', 'CATTLE', 'PRODUCTION_BATCH'));
