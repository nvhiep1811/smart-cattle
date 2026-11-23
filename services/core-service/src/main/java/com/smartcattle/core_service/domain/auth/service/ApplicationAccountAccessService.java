package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.api.ApplicationAccountAccess;
import com.smartcattle.core_service.domain.auth.api.AuthenticatedSessionOrigins;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.auth.repository.AuthenticationOriginRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ApplicationAccountAccessService implements ApplicationAccountAccess {
    private final AuthenticatedSessionOrigins origins;
    private final AuthenticationOriginRepository repository;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public AuthenticationOrigin lockCurrent() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getDetails() instanceof AuthenticationOrigin))
            throw new AppException(ErrorCode.UNAUTHORIZED);
        var origin = origins.current();
        if (!repository.lockCurrent(origin)) throw new AppException(ErrorCode.UNAUTHORIZED);
        return origin; // Preserve the original login generation, not the latest account counter.
    }
}
