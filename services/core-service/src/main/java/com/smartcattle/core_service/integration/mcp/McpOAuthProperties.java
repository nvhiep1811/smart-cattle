package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Operator-owned trust and pre-registration. Never inferred from Host/Forwarded headers. */
@ConfigurationProperties("app.mcp.oauth")
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public record McpOAuthProperties(URI issuer, URI resource, Path signingKeyFile, String keyId,
                                 List<Client> clients, Duration browserSessionTtl,
                                 boolean advertiseOfflineAccessInResourceMetadata, Duration refreshIdleTimeout) {
    public static final String OFFLINE_ACCESS = "offline_access";

    public McpOAuthProperties(URI issuer, URI resource, Path signingKeyFile, String keyId,
                              List<Client> clients, Duration browserSessionTtl) {
        this(issuer, resource, signingKeyFile, keyId, clients, browserSessionTtl, false);
    }

    public McpOAuthProperties(URI issuer, URI resource, Path signingKeyFile, String keyId,
                              List<Client> clients, Duration browserSessionTtl, boolean advertiseOfflineAccessInResourceMetadata) {
        this(issuer, resource, signingKeyFile, keyId, clients, browserSessionTtl, advertiseOfflineAccessInResourceMetadata, null);
    }

    @ConstructorBinding
    public McpOAuthProperties {
        browserSessionTtl = browserSessionTtl == null ? Duration.ofMinutes(15) : browserSessionTtl;
        refreshIdleTimeout = refreshIdleTimeout == null ? Duration.ofHours(1) : refreshIdleTimeout;
        if (refreshIdleTimeout.compareTo(Duration.ofMinutes(15)) < 0 || refreshIdleTimeout.compareTo(Duration.ofDays(30)) > 0)
            throw new IllegalArgumentException("MCP OAuth refresh idle timeout must be between PT15M and P30D");
        if (!canonicalHttps(issuer) || issuer.toString().endsWith("/") || !canonicalHttps(resource)
                || !resource.toString().equals(issuer + "/mcp") || signingKeyFile == null
                || keyId == null || !keyId.matches("[A-Za-z0-9._-]{1,80}") || clients == null || clients.isEmpty()
                || clients.size() > 16 || clients.stream().map(Client::id).distinct().count() != clients.size()
                || browserSessionTtl.compareTo(Duration.ofMinutes(5)) < 0
                || browserSessionTtl.compareTo(Duration.ofMinutes(30)) > 0)
            throw new IllegalArgumentException("Invalid MCP OAuth operator configuration");
        if (advertiseOfflineAccessInResourceMetadata && clients.stream().anyMatch(client -> !client.refreshEnabled()))
            throw new IllegalArgumentException("MCP offline access discovery requires refresh to be enabled for every registered client");
        clients = List.copyOf(clients);
    }
    public boolean refreshEnabled(String clientId) {
        return clients.stream().anyMatch(client -> client.id().equals(clientId) && client.refreshEnabled());
    }

    public static Set<String> businessScopes(Set<String> scopes) {
        if (!scopes.contains(OFFLINE_ACCESS)) return scopes;
        var business = new HashSet<>(scopes);
        business.remove(OFFLINE_ACCESS);
        return Set.copyOf(business);
    }

    public record Client(String id, String name, Set<URI> redirectUris, Set<String> scopes, boolean refreshEnabled) {
        public Client(String id, String name, Set<URI> redirectUris, Set<String> scopes) {
            this(id, name, redirectUris, scopes, false);
        }

        @ConstructorBinding
        public Client {
            if (id == null || !id.matches("[A-Za-z0-9._:-]{1,128}") || name == null || name.isBlank()
                    || name.length() > 80 || name.chars().anyMatch(Character::isISOControl)
                    || redirectUris == null || redirectUris.isEmpty() || redirectUris.size() > 5
                    || redirectUris.stream().anyMatch(uri -> !redirect(uri)) || !McpGrantDtos.validScopes(scopes))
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
