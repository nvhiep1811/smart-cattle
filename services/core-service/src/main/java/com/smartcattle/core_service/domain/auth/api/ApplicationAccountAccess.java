package com.smartcattle.core_service.domain.auth.api;

/** Locks and revalidates an application JWT account, not an OAuth/MCP or browser session. */
public interface ApplicationAccountAccess {
    AuthenticationOrigin lockCurrent();
}
