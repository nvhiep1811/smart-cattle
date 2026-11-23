package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;

/** Operator-owned trust and pre-registration. Never inferred from Host/Forwarded headers. */
@ConfigurationProperties("app.mcp.oauth")
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public record McpOAuthProperties(URI issuer, URI resource, Path signingKeyFile, String keyId,
                                 List<Client> clients, Duration browserSessionTtl) {
    public McpOAuthProperties {
        browserSessionTtl = browserSessionTtl == null ? Duration.ofMinutes(15) : browserSessionTtl;
        if (!canonicalHttps(issuer) || issuer.toString().endsWith("/") || !canonicalHttps(resource)
                || !resource.toString().equals(issuer + "/mcp") || signingKeyFile == null
                || keyId == null || !keyId.matches("[A-Za-z0-9._-]{1,80}") || clients == null || clients.isEmpty()
                || clients.size() > 16 || clients.stream().map(Client::id).distinct().count() != clients.size()
                || browserSessionTtl.compareTo(Duration.ofMinutes(5)) < 0
                || browserSessionTtl.compareTo(Duration.ofMinutes(30)) > 0)
            throw new IllegalArgumentException("Invalid MCP OAuth operator configuration");
        clients = List.copyOf(clients);
    }
    public record Client(String id, String name, Set<URI> redirectUris, Set<String> scopes) {
        public Client {
            if (id == null || !id.matches("[A-Za-z0-9._:-]{1,128}") || name == null || name.isBlank()
                    || name.length() > 80 || name.chars().anyMatch(Character::isISOControl)
                    || redirectUris == null || redirectUris.isEmpty() || redirectUris.size() > 5
                    || redirectUris.stream().anyMatch(uri -> !redirect(uri)) || scopes == null || scopes.isEmpty()
                    || !McpGrantDtos.SCOPES.containsAll(scopes))
                throw new IllegalArgumentException("Invalid MCP public client registration");
            redirectUris = Set.copyOf(redirectUris); scopes = Set.copyOf(scopes);
        }
    }
    static boolean canonicalHttps(URI uri) {
        return canonical(uri) && "https".equals(uri.getScheme());
    }
    private static boolean redirect(URI uri) {
        if (!canonical(uri) || uri.toString().contains("*") || uri.getRawPath() == null || uri.getRawPath().isBlank()) return false;
        return "https".equals(uri.getScheme()) || ("http".equals(uri.getScheme())
                && Set.of("127.0.0.1", "[::1]").contains(uri.getHost()) && uri.getPort() > 0);
    }
    private static boolean canonical(URI uri) {
        return uri != null && uri.getHost() != null && uri.getUserInfo() == null && uri.getRawQuery() == null
                && uri.getFragment() == null && uri.equals(uri.normalize()) && !uri.toString().contains("%");
    }
    @Override public String toString() { return "McpOAuthConfiguration[REDACTED]"; }
}
