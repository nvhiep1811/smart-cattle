package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.mcp.service.McpGrantAccessService;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.HttpIdentity;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderNotFoundException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.server.resource.BearerTokenError;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;
import org.springframework.stereotype.Component;

/** Request-local authentication: never persists an MCP credential in a browser session. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public class McpAuthenticationManager implements AuthenticationManager {
    private final McpTokenCodec tokens;
    private final McpGrantAccessService grants;

    @Override
    public Authentication authenticate(Authentication authentication) {
        if (!(authentication instanceof BearerTokenAuthenticationToken bearer))
            throw new ProviderNotFoundException("MCP resource authentication only supports bearer credentials");
        try {
            var binding = tokens.decode(bearer.getToken());
            var authorized = grants.authorize(binding);
            var authorities = authorized.context().scopes().stream().sorted()
                    .map(scope -> new SimpleGrantedAuthority("SCOPE_" + scope)).toList();
            var result = UsernamePasswordAuthenticationToken.authenticated(authorized.actor(), null, authorities);
            result.setDetails(new HttpIdentity(binding, authorized.context(), authorized.authenticationOrigin()));
            return result;
        } catch (AppException failure) {
            if (failure.getErrorCode() == ErrorCode.FORBIDDEN
                    || failure.getErrorCode() == ErrorCode.FARM_REAUTHENTICATION_REQUIRED) {
                throw new OAuth2AuthenticationException(new BearerTokenError("insufficient_scope",
                        HttpStatus.FORBIDDEN, "Current MCP access is not permitted", null));
            }
            throw invalidToken();
        } catch (IllegalArgumentException invalidContext) {
            throw invalidToken();
        }
    }

    private OAuth2AuthenticationException invalidToken() {
        return new OAuth2AuthenticationException(new OAuth2Error("invalid_token", "MCP authentication failed", null));
    }
}
