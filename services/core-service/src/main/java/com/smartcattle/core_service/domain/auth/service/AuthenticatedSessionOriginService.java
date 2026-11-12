package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.api.AuthenticatedSessionOrigins;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.auth.dto.AuthenticatedIdentity;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.AuthenticationOriginRepository;
import java.util.UUID;
import java.util.Collection;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service @RequiredArgsConstructor
public class AuthenticatedSessionOriginService implements AuthenticatedSessionOrigins {
    private final AuthenticationOriginRepository origins;

    @Override public AuthenticationOrigin current() { return from(SecurityContextHolder.getContext().getAuthentication()); }

    @Override public AuthenticationOrigin from(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) throw denied();
        UUID actor;
        long version;
        if (authentication.getPrincipal() instanceof User user) {
            actor = user.getId(); version = user.getTokenVersion();
        } else if (authentication.getPrincipal() instanceof UserDetails) {
            try {
                actor = UUID.fromString(authentication.getName());
                if (!actor.toString().equals(authentication.getName())) throw denied();
                var identity = AuthenticatedIdentity.fromSessionDetails(actor, authentication.getDetails());
                version = identity.tokenVersion();
                return new AuthenticationOrigin(actor, version, identity.authenticationGeneration());
            } catch (IllegalArgumentException malformed) { throw denied(); }
        } else throw denied();
        Object details = authentication.getDetails();
        AuthenticationOrigin origin = details instanceof AuthenticationOrigin value ? value
                : details instanceof Carrier carrier ? carrier.authenticationOrigin()
                : new AuthenticationOrigin(actor, version, 0); // Pre-cutover bearer compatibility only.
        if (origin == null || !origin.userId().equals(actor) || origin.tokenVersion() != version) throw denied();
        return origin;
    }

    @Override @Transactional(propagation = Propagation.MANDATORY)
    public long lockLatestGeneration(UUID userId) { return origins.lockLatestGeneration(userId); }

    @Override @Transactional(propagation = Propagation.MANDATORY)
    public boolean isRevoked(AuthenticationOrigin origin) { return origins.isRevoked(origin); }

    @Override @Transactional(propagation = Propagation.MANDATORY)
    public Set<Long> revokedGenerations(UUID userId, long tokenVersion, Collection<Long> generations) {
        return origins.revokedGenerations(userId, tokenVersion, generations);
    }

    private AppException denied() { return new AppException(ErrorCode.UNAUTHORIZED); }
}
