package com.smartcattle.core_service.integration.mcp;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.Set;
import java.util.UUID;

@ConfigurationProperties("app.mcp.access")
@ConditionalOnProperty(prefix = "app.mcp", name = "enabled", havingValue = "true")
public record McpAccessProperties(Set<UUID> allowedFarms, Duration grantTtl) {
    public McpAccessProperties {
        allowedFarms = allowedFarms == null ? Set.of() : Set.copyOf(allowedFarms);
        grantTtl = grantTtl == null ? Duration.ofDays(1) : grantTtl;
        if (grantTtl.isNegative() || grantTtl.isZero() || grantTtl.compareTo(Duration.ofDays(30)) > 0)
            throw new IllegalArgumentException("MCP grant lifetime must be within 30 days");
    }
    @Override public String toString() { return "McpAccessProperties[REDACTED]"; }
}
