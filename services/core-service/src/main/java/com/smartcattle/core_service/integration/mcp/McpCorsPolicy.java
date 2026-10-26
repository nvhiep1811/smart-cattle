package com.smartcattle.core_service.integration.mcp;

import java.net.URI;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/** Operator-registered origins only; bearer clients must never receive browser-session credentials. */
public final class McpCorsPolicy {
    private McpCorsPolicy() { }

    public static List<String> origins(McpOAuthProperties properties) {
        return Stream.concat(Stream.of(origin(properties.issuer())), properties.clients().stream()
                .flatMap(client -> client.redirectUris().stream()).map(McpCorsPolicy::origin)).distinct().toList();
    }

    public static UrlBasedCorsConfigurationSource source(McpOAuthProperties properties) {
        return source(properties, false);
    }
    public static UrlBasedCorsConfigurationSource source(McpOAuthProperties properties, boolean sessions) {
        var policy = new CorsConfiguration();
        policy.setAllowedOrigins(origins(properties));
        policy.setAllowedMethods(sessions ? List.of("GET", "POST", "DELETE", "OPTIONS") : List.of("GET", "POST", "OPTIONS"));
        policy.setAllowedHeaders(List.of("Authorization", "Content-Type", "Accept", "MCP-Protocol-Version", "MCP-Session-Id", "Last-Event-ID"));
        policy.setExposedHeaders(sessions ? List.of("WWW-Authenticate", "MCP-Protocol-Version", "Retry-After", "MCP-Session-Id")
                : List.of("WWW-Authenticate", "MCP-Protocol-Version", "Retry-After"));
        policy.setAllowCredentials(false); policy.setMaxAge(600L);
        var source = new UrlBasedCorsConfigurationSource();
        for (String path : List.of("/mcp", "/oauth2/token", "/oauth2/jwks", "/.well-known/**")) {
            source.registerCorsConfiguration(path, policy);
        }
        return source;
    }

    private static String origin(URI uri) { return uri.getScheme() + "://" + uri.getRawAuthority(); }
}
