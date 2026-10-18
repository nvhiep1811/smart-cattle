package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.domain.auth.service.AuthService;
import com.smartcattle.core_service.domain.business_tool.service.HumanApprovalAuthenticationProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public class McpBrowserAuthenticationProvider extends HumanApprovalAuthenticationProvider {
    public McpBrowserAuthenticationProvider(AuthService accounts) { super(accounts); }
}
