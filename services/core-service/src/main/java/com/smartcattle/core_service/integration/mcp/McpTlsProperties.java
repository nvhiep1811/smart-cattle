package com.smartcattle.core_service.integration.mcp;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Optional private TLS connector. It never changes the existing REST connector or trusts forwarding headers. */
@ConfigurationProperties("app.mcp.tls")
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public record McpTlsProperties(Boolean enabled, Integer port, Path keyStoreFile, String keyStorePassword) {
    public McpTlsProperties {
        enabled = Boolean.TRUE.equals(enabled); port = port == null ? 8443 : port;
        if (enabled && (port < 1024 || port > 65535 || keyStoreFile == null || !keyStoreFile.isAbsolute()
                || !Files.isRegularFile(keyStoreFile, LinkOption.NOFOLLOW_LINKS)
                || keyStorePassword == null || keyStorePassword.length() < 8 || keyStorePassword.length() > 4096))
            throw new IllegalArgumentException("Invalid MCP TLS operator configuration");
    }
    @Override public String toString() { return "McpTlsProperties[REDACTED]"; }
}
