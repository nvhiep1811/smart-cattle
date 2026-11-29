-- Existing pending feed proposals are not backfilled from mutable catalog data.
CREATE TABLE mcp_proposal_feed_units (
    proposal_id UUID PRIMARY KEY REFERENCES agent_action_proposals(id) ON DELETE CASCADE,
    unit VARCHAR(40) NOT NULL CHECK (btrim(unit) <> '')
);
