package com.smartcattle.core_service.domain.business_tool.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.auth.dto.PasswordLoginRequest;
import com.smartcattle.core_service.domain.auth.service.AuthService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.stereotype.Component;

/** Existing account password/lockout policy, not an application-token or MCP-token issuer. */
@Component @RequiredArgsConstructor
@ConditionalOnExpression("${app.mcp.enabled:false} || ${app.approvals.human.enabled:false}")
public class HumanApprovalAuthenticationProvider implements AuthenticationProvider {
    public static final String AUTHORITY = "HUMAN_APPROVAL_BROWSER";
    private final AuthService accounts;
    @Override public Authentication authenticate(Authentication authentication) {
        if (!(authentication.getPrincipal() instanceof String username) || username.isBlank() || username.length() > 254
                || !(authentication.getCredentials() instanceof String password) || password.isEmpty() || password.length() > 128)
            throw invalid();
        PasswordLoginRequest request = new PasswordLoginRequest();
        request.setUsernameOrEmail(username); request.setPassword(password);
        try {
            var identity = accounts.authenticatePassword(request);
            var authorities = List.of(new SimpleGrantedAuthority(AUTHORITY));
            var principal = new User(identity.userId().toString(), "", authorities);
            var result = UsernamePasswordAuthenticationToken.authenticated(principal, null, authorities);
            result.setDetails(Long.toString(identity.tokenVersion()));
            return result;
        } catch (AppException denied) { throw invalid(); }
        finally { request.setPassword(null); }
    }
    @Override public boolean supports(Class<?> authentication) { return UsernamePasswordAuthenticationToken.class.equals(authentication); }
    private BadCredentialsException invalid() { return new BadCredentialsException("Sign-in could not be completed"); }
}
