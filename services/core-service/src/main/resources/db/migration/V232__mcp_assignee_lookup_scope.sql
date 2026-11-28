-- Extend the allowed scope combinations without granting new access to existing rows.
ALTER TABLE mcp_grants DROP CONSTRAINT ck_mcp_grant_scopes;
ALTER TABLE mcp_grants ADD CONSTRAINT ck_mcp_grant_scopes CHECK (scopes IN (
    'mcp.read', 'mcp.propose', 'mcp.propose mcp.read',
    'mcp.assignees.read mcp.read', 'mcp.assignees.read mcp.propose mcp.read'
));
