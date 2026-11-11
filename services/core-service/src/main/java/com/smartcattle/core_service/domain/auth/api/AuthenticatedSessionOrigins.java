package com.smartcattle.core_service.domain.auth.api;

import java.util.UUID;
import java.util.Collection;
import java.util.Set;
import org.springframework.security.core.Authentication;

/** Auth-owned origin parsing and account-counter lock; Farm owns membership cutoffs. */
public interface AuthenticatedSessionOrigins {
    AuthenticationOrigin current();
    AuthenticationOrigin from(Authentication authentication);
    long lockLatestGeneration(UUID userId);
    boolean isRevoked(AuthenticationOrigin origin);
    Set<Long> revokedGenerations(UUID userId, long tokenVersion, Collection<Long> generations);

    /** Implemented only by server-created protocol adapters, never populated from a request body. */
    interface Carrier {
        AuthenticationOrigin authenticationOrigin();
    }
}
