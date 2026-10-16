package com.smartcattle.core_service.integration.mcp;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Operational abuse limits, not AI inference or commercial entitlement quotas. */
@ConfigurationProperties("app.mcp.traffic")
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public record McpTrafficProperties(Integer userPerMinute, Integer farmPerMinute, Integer clientPerMinute) {
    public McpTrafficProperties {
        userPerMinute = limit(userPerMinute, 60); farmPerMinute = limit(farmPerMinute, 240); clientPerMinute = limit(clientPerMinute, 600);
    }
    private static int limit(Integer value, int fallback) {
        int result = value == null ? fallback : value;
        if (result < 1 || result > 10000) throw new IllegalArgumentException("MCP traffic limit must be between 1 and 10000");
        return result;
    }
}
