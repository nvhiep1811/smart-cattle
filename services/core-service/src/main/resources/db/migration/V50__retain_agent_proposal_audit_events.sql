ALTER TABLE agent_action_proposal_events
    DROP CONSTRAINT agent_action_proposal_events_proposal_id_fkey;

ALTER TABLE agent_action_proposal_events
    ADD CONSTRAINT agent_action_proposal_events_proposal_id_fkey
    FOREIGN KEY (proposal_id) REFERENCES agent_action_proposals(id);
