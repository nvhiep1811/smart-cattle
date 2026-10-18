package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.config.HumanApprovalSecurityConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockServletContext;
import static org.assertj.core.api.Assertions.*;

class McpOAuthSessionCookieTest {
    @Test void onlyTheDedicatedHumanSessionCookieIsConfiguredSecureHttpOnlyAndLax() throws Exception {
        var context = new MockServletContext();
        new HumanApprovalSecurityConfiguration().mcpSessionCookie().onStartup(context);
        var cookie = context.getSessionCookieConfig();
        assertThat(cookie.getName()).isEqualTo("SMARTCATTLE_MCP_SESSION");
        assertThat(cookie.isHttpOnly()).isTrue(); assertThat(cookie.isSecure()).isTrue();
        assertThat(cookie.getAttribute("SameSite")).isEqualTo("Lax");
    }
}
