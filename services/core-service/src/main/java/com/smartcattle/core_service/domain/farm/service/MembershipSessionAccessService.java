package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.api.AuthenticatedSessionOrigins;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.farm.api.MembershipSessionAccess;
import com.smartcattle.core_service.domain.farm.api.MembershipSessionRevokedEvent;
import com.smartcattle.core_service.domain.farm.repository.MembershipSessionRepository;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MembershipSessionAccessService implements MembershipSessionAccess {
    private final AuthenticatedSessionOrigins origins;
    private final MembershipSessionRepository sessions;
    private final ApplicationEventPublisher events;

    @Autowired
    public MembershipSessionAccessService(AuthenticatedSessionOrigins origins,
                                          MembershipSessionRepository sessions,
                                          ApplicationEventPublisher events) {
        this.origins = origins;
        this.sessions = sessions;
        this.events = events;
    }

    public MembershipSessionAccessService(AuthenticatedSessionOrigins origins,
                                          MembershipSessionRepository sessions) {
        this(origins, sessions, event -> { });
    }

    @Override public void require(UUID farm, UUID actor) {
        var origin = origins.current();
        if (!origin.userId().equals(actor)) throw new AppException(ErrorCode.FORBIDDEN);
        require(farm, origin);
    }

    @Override public void require(UUID farm, AuthenticationOrigin origin) {
        if (farm == null || origin == null) throw new AppException(ErrorCode.FORBIDDEN);
        var current = sessions.current(farm, origin.userId()).orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
        if (!current.enabled() || !"ACTIVE".equals(current.status()) || current.tokenVersion() != origin.tokenVersion())
            throw new AppException(ErrorCode.FORBIDDEN);
        if (current.requiredAfterGeneration() != null && origin.generation() <= current.requiredAfterGeneration())
            throw new AppException(ErrorCode.FARM_REAUTHENTICATION_REQUIRED);
    }

    /** Protocol consent locks the same farm/account order as employer revocation before issuing a new grant. */
    @Override @Transactional(propagation = Propagation.MANDATORY)
    public void lock(UUID farm, AuthenticationOrigin origin) {
        if (origin == null || !sessions.lockActiveFarm(farm)) throw new AppException(ErrorCode.FORBIDDEN);
        origins.lockLatestGeneration(origin.userId());
        require(farm, origin);
    }

    /** Caller already holds the farm lock and has authorized this exact Worker membership. */
    @Override @Transactional(propagation = Propagation.MANDATORY)
    public void revoke(UUID farm, UUID membership, UUID actor) {
        long latest = origins.lockLatestGeneration(actor);
        if (!sessions.revoke(farm, membership, actor, latest)) throw new AppException(ErrorCode.FORBIDDEN);
        events.publishEvent(new MembershipSessionRevokedEvent(farm, actor));
    }
}
