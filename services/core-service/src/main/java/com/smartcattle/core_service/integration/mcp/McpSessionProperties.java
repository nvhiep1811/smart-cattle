package com.smartcattle.core_service.integration.mcp;

import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Separate protocol sessions, never browser authentication or authorization grants. */
@ConfigurationProperties("app.mcp.session")
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public record McpSessionProperties(boolean enabled, int maxSessions, int maxStreams,
                                   Duration absoluteTtl, Duration idleTimeout) {
    public McpSessionProperties {
        maxSessions = maxSessions == 0 ? 64 : maxSessions;
        maxStreams = maxStreams == 0 ? 128 : maxStreams;
        absoluteTtl = absoluteTtl == null ? Duration.ofMinutes(5) : absoluteTtl;
        idleTimeout = idleTimeout == null ? Duration.ofSeconds(30) : idleTimeout;
        if (maxSessions < 1 || maxSessions > 256 || maxStreams < 4 || maxStreams > 512
                || absoluteTtl.compareTo(Duration.ofSeconds(10)) < 0 || absoluteTtl.compareTo(Duration.ofMinutes(5)) > 0
                || idleTimeout.compareTo(Duration.ofSeconds(5)) < 0 || idleTimeout.compareTo(Duration.ofMinutes(1)) > 0)
            throw new IllegalArgumentException("Invalid MCP session limits");
    }
}
