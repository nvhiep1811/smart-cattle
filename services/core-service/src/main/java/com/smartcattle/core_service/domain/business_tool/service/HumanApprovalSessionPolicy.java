package com.smartcattle.core_service.domain.business_tool.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.config.properties.HumanApprovalProperties;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.business_tool.spi.HumanApprovalSessionConstraint;
import java.net.URI;
import java.time.Duration;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;

/** A native browser identity is never inferred from an application JWT or MCP bearer. */
@Service @RequiredArgsConstructor
@ConditionalOnExpression("${app.mcp.enabled:false} || ${app.approvals.human.enabled:false}")
public class HumanApprovalSessionPolicy {
    public static final String LOGIN_AT = "MCP_LOGIN_AT"; // Legacy scalar session key, retained for compatibility.
    private final UserRepository users;
    private final HumanApprovalProperties properties;
    private final ObjectProvider<HumanApprovalSessionConstraint> constraints;

    public User require(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated() || !(authentication.getPrincipal() instanceof UserDetails)
                || authentication.getAuthorities().stream().noneMatch(authority -> HumanApprovalAuthenticationProvider.AUTHORITY.equals(authority.getAuthority())
                    || "MCP_BROWSER".equals(authority.getAuthority()))
                || !(authentication.getDetails() instanceof String version) || !version.matches("0|[1-9][0-9]{0,18}")) throw denied();
        try {
            UUID id = UUID.fromString(authentication.getName());
            if (!id.toString().equals(authentication.getName())) throw denied();
            User user = users.findById(id).orElseThrow(this::denied);
            if (!user.isEnabled() || !user.isEmailVerified() || user.getTokenVersion() != Long.parseLong(version)) throw denied();
            return user;
        } catch (IllegalArgumentException malformed) { throw denied(); }
    }
    public Duration ttl() {
        var constraint = constraints.getIfAvailable();
        return constraint != null && constraint.maximumTtl().compareTo(properties.sessionTtl()) < 0
                ? constraint.maximumTtl() : properties.sessionTtl();
    }
    public URI origin() {
        var constraint = constraints.getIfAvailable();
        URI configured = properties.origin();
        if (configured == null && constraint != null) configured = constraint.requiredOrigin();
        if (configured == null || constraint != null && !sameOrigin(configured, constraint.requiredOrigin()))
            throw new IllegalArgumentException("Shared human and OAuth browser origins must match");
        return URI.create(configured.getScheme() + "://" + configured.getRawAuthority());
    }
    public static boolean sameOrigin(URI first, URI second) {
        return first != null && second != null && first.getScheme().equals(second.getScheme())
                && first.getHost().equalsIgnoreCase(second.getHost()) && port(first) == port(second);
    }
    private static int port(URI uri) { return uri.getPort() < 0 ? 443 : uri.getPort(); }
    private AppException denied() { return new AppException(ErrorCode.UNAUTHORIZED); }
}
