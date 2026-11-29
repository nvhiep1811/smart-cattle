package com.smartcattle.core_service.domain.business_tool.dto;

import java.util.Set;
import java.util.UUID;

public final class BusinessToolDtos {
    private BusinessToolDtos() { }
    public static final String MCP_READ_SCOPE = "mcp.read";
    public static final String MCP_ASSIGNEES_READ_SCOPE = "mcp.assignees.read";
    public enum Mode { READ, PROPOSE }
    public record Definition(String name, String description, Mode mode, String requiredScope,
                             boolean ownerOnly, String inputSchema, String outputContract) { }
    /** Constructed only by a trusted authentication adapter, never from tool arguments. */
    public record Context(UUID actorId, UUID farmId, String clientId, Set<String> scopes) {
        public Context {
            if (actorId == null || farmId == null || clientId == null
                    || !clientId.matches("[A-Za-z0-9._:-]{1,128}") || scopes == null)
                throw new IllegalArgumentException("Invalid business tool identity");
            scopes = Set.copyOf(scopes);
        }
        @Override public String toString() { return "BusinessToolContext[REDACTED]"; }
    }
}
