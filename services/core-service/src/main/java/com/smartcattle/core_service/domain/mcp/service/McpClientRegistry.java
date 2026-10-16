package com.smartcattle.core_service.domain.mcp.service;

import java.util.Set;

/** Implemented by the Authorization Server's pre-registered public-client adapter, not by tool input. */
@FunctionalInterface
public interface McpClientRegistry {
    boolean isRegistered(String clientId);
    /** Unknown client permissions fail closed; an adapter must declare its current scopes explicitly. */
    default Set<String> permittedScopes(String clientId) { return Set.of(); }
}
