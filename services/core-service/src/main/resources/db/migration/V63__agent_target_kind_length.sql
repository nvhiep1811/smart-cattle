-- PRODUCTION_BATCH is 16 characters; the original target_kind VARCHAR(10) cannot store it.
ALTER TABLE agent_action_proposals
    ALTER COLUMN target_kind TYPE VARCHAR(20);
