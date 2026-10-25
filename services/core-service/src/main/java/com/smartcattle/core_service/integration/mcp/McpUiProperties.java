package com.smartcattle.core_service.integration.mcp;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.mcp.ui")
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public record McpUiProperties(boolean enabled, boolean urlNavigationEnabled) {
    public void requireSession(boolean sessionEnabled) {
        if ((enabled || urlNavigationEnabled) && !sessionEnabled)
            throw new IllegalArgumentException("MCP Apps/URL navigation require the explicitly enabled session transport");
    }
}
