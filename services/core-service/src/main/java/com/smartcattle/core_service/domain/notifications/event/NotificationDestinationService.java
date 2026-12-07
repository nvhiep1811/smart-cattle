package com.smartcattle.core_service.domain.notifications.event;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.api.ApplicationAccountAccess;
import com.smartcattle.core_service.domain.auth.api.AuthenticatedSessionOrigins;
import com.smartcattle.core_service.domain.farm.api.MembershipSessionAccess;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.smartcattle.core_service.domain.notifications.api.NotificationResourceAuthority;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NotificationDestinationService {
    private final AuthenticatedSessionOrigins origins;
    private final ApplicationAccountAccess accounts;
    private final MembershipSessionAccess memberships;
    private final NotificationDestinationRepository repository;
    private final Map<Code, NotificationResourceAuthority> authorities;

    public NotificationDestinationService(AuthenticatedSessionOrigins origins, ApplicationAccountAccess accounts,
            MembershipSessionAccess memberships, NotificationDestinationRepository repository, List<NotificationResourceAuthority> sources) {
        this.origins = origins; this.accounts = accounts; this.memberships = memberships; this.repository = repository;
        var registry = new EnumMap<Code, NotificationResourceAuthority>(Code.class);
        for (var source : sources) for (var code : source.codes())
            if (registry.putIfAbsent(code, source) != null) throw new IllegalArgumentException("Duplicate notification authority");
        authorities = Map.copyOf(registry);
    }

    @Transactional
    public NotificationDestination resolve(UUID id) {
        var origin = origins.current();
        // Owned, current metadata first; never take a farm ID from the client/push payload.
        var preliminary = repository.current(id, origin, Instant.now()).orElseThrow(this::missing);
        try {
            // Existing revocation order is FARM -> USER. Do not invert it with a user-first read lock.
            memberships.lock(preliminary.farmId(), origin);
        } catch (AppException revoked) {
            if (revoked.getErrorCode() == ErrorCode.FORBIDDEN || revoked.getErrorCode() == ErrorCode.FARM_REAUTHENTICATION_REQUIRED) throw missing();
            throw revoked;
        }
        accounts.lockCurrent();
        var event = repository.current(id, origin, Instant.now()).orElseThrow(this::missing);
        var authority = authorities.get(event.code());
        if (authority == null || !authority.isCurrent(event) || !event.expiresAt().isAfter(Instant.now())) throw missing();
        var inboxNotificationId = repository.inboxNotificationId(id, origin, event.farmId()).orElse(null);
        return new NotificationDestination(id, event.farmId(),
                NotificationDestination.Kind.valueOf(event.code().resourceType()), event.resourceId(), inboxNotificationId);
    }
    private AppException missing() { return new AppException(ErrorCode.RESOURCE_NOT_FOUND); }
}
