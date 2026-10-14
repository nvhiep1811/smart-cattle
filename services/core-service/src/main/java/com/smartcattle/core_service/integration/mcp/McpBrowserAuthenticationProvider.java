package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.auth.dto.PasswordLoginRequest;
import com.smartcattle.core_service.domain.auth.service.AuthService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public class McpBrowserAuthenticationProvider implements AuthenticationProvider {
    private final AuthService accounts;

    @Override public Authentication authenticate(Authentication authentication) {
        if (!(authentication.getPrincipal() instanceof String username) || username.isBlank() || username.length() > 254
                || !(authentication.getCredentials() instanceof String password) || password.isEmpty() || password.length() > 128)
            throw invalid();
        PasswordLoginRequest request = new PasswordLoginRequest();
        request.setUsernameOrEmail(username); request.setPassword(password);
        try {
            var identity = accounts.authenticatePassword(request);
            var authorities = List.of(new SimpleGrantedAuthority("MCP_BROWSER"));
            var principal = new User(identity.userId().toString(), "", authorities);
            var result = UsernamePasswordAuthenticationToken.authenticated(principal, null, authorities);
            // Keep metadata scalar; do not loosen the native mapper's polymorphic type allowlist.
            result.setDetails(Long.toString(identity.tokenVersion()));
            return result;
        } catch (AppException failure) { throw invalid(); }
        finally { request.setPassword(null); }
    }

    @Override public boolean supports(Class<?> authentication) {
        return UsernamePasswordAuthenticationToken.class.equals(authentication);
    }
    private BadCredentialsException invalid() { return new BadCredentialsException("Sign-in could not be completed"); }
}
