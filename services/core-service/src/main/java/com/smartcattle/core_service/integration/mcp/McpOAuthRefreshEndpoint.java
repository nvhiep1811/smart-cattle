package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.Grant;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AccessTokenAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContextHolder;
import org.springframework.security.oauth2.server.authorization.token.DefaultOAuth2TokenContext;
import org.springframework.security.oauth2.server.authorization.token.JwtGenerator;
import org.springframework.security.web.authentication.AuthenticationConverter;

import static com.smartcattle.core_service.integration.mcp.McpOAuthRefreshTokens.error;

/** Only registered as a token-endpoint extension. Never installs a browser or client session. */
public final class McpOAuthRefreshEndpoint implements AuthenticationConverter, AuthenticationProvider {
    private final RegisteredClientRepository clients;
    private final McpOAuthRefreshTokens refreshTokens;
    private final JwtGenerator jwt;
    private final boolean enabled;

    public McpOAuthRefreshEndpoint(RegisteredClientRepository clients, McpOAuthRefreshTokens refreshTokens, JwtGenerator jwt,
            boolean enabled) {
        this.clients = clients;
        this.refreshTokens = refreshTokens;
        this.jwt = jwt;
        this.enabled = enabled;
    }

    @Override public Authentication convert(HttpServletRequest request) {
        if (!AuthorizationGrantType.REFRESH_TOKEN.getValue().equals(request.getParameter("grant_type"))) return null;
        if (request.getQueryString() != null || request.getHeader("Authorization") != null
                || request.getParameter("client_secret") != null || request.getParameter("client_assertion") != null
                || request.getParameterMap().values().stream().anyMatch(values -> values.length != 1))
            throw error("invalid_request");
        try {
            if (!MediaType.APPLICATION_FORM_URLENCODED.includes(MediaType.parseMediaType(request.getContentType())))
                throw error("invalid_request");
        } catch (IllegalArgumentException malformed) {
            throw error("invalid_request");
        }
        String client = request.getParameter("client_id");
        String refresh = request.getParameter("refresh_token");
        String scope = request.getParameter("scope");
        if (client == null || !client.matches("[A-Za-z0-9._:-]{1,128}") || refresh == null || refresh.isBlank())
            throw error("invalid_request");
        if (scope != null && (scope.length() > 64 || !scope.matches("[a-z.]+( [a-z.]+)*")))
            throw error("invalid_scope");
        if (!enabled) throw error("unsupported_grant_type");
        return new Request(client, refresh, request.getParameter("resource"),
                scope == null ? null : Arrays.stream(scope.split(" ")).collect(Collectors.toUnmodifiableSet()));
    }

    @Override public Authentication authenticate(Authentication authentication) {
        var request = (Request) authentication;
        var client = clients.findByClientId(request.clientId);
        if (client == null || !client.getClientAuthenticationMethods().contains(ClientAuthenticationMethod.NONE)
                || !client.getScopes().contains(McpOAuthProperties.OFFLINE_ACCESS)) throw error("invalid_grant");
        var principal = new OAuth2ClientAuthenticationToken(client, ClientAuthenticationMethod.NONE, null);
        var rotated = refreshTokens.rotate(request.clientId, request.secret, request.resource, request.scopes,
                (grant, scopes) -> mint(grant, scopes, principal, request));
        return new OAuth2AccessTokenAuthenticationToken(client, principal, rotated.access(), rotated.refresh());
    }

    private OAuth2AccessToken mint(Grant grant, Set<String> scopes, OAuth2ClientAuthenticationToken principal, Request request) {
        var client = principal.getRegisteredClient();
        var authorization = OAuth2Authorization.withRegisteredClient(client)
                .principalName(grant.userId().toString()).authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .attribute(McpOAuthGuardedAuthorizationService.GRANT, grant.id().toString()).authorizedScopes(grant.scopes()).build();
        var context = DefaultOAuth2TokenContext.builder().registeredClient(client).principal(principal)
                .authorization(authorization).authorizedScopes(scopes).tokenType(OAuth2TokenType.ACCESS_TOKEN)
                .authorizationServerContext(AuthorizationServerContextHolder.getContext())
                .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN).authorizationGrant(request).build();
        var token = jwt.generate(context);
        if (token == null) throw error("server_error");
        return new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, token.getTokenValue(),
                token.getIssuedAt(), token.getExpiresAt(), scopes);
    }

    @Override public boolean supports(Class<?> type) { return Request.class.equals(type); }

    private static final class Request extends AbstractAuthenticationToken {
        private final String clientId;
        private final String secret;
        private final String resource;
        private final Set<String> scopes;

        private Request(String clientId, String secret, String resource, Set<String> scopes) {
            super(List.of());
            this.clientId = clientId;
            this.secret = secret;
            this.resource = resource;
            this.scopes = scopes;
        }

        @Override public String getPrincipal() { return clientId; }
        @Override public String getCredentials() { return secret; }
    }
}
