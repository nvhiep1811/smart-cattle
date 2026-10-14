package com.smartcattle.core_service.domain.mcp.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import java.util.UUID;

@Service @RequiredArgsConstructor
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public class McpBrowserSessionPolicy {
    private final UserRepository users;
    public User require(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof org.springframework.security.core.userdetails.User)
                || authentication.getAuthorities().stream().noneMatch(authority -> authority.getAuthority().equals("MCP_BROWSER"))
                || !(authentication.getDetails() instanceof String version) || !version.matches("0|[1-9][0-9]{0,18}")) throw denied();
        try {
            User user = users.findById(UUID.fromString(authentication.getName())).orElseThrow(this::denied);
            if (!user.isEnabled() || !user.isEmailVerified() || user.getTokenVersion() != Long.parseLong(version)) throw denied();
            return user;
        } catch (IllegalArgumentException invalidIdentity) { throw denied(); }
    }
    private AppException denied() { return new AppException(ErrorCode.UNAUTHORIZED); }
}
