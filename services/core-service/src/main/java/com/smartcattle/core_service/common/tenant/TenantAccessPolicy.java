package com.smartcattle.core_service.common.tenant;

import com.smartcattle.core_service.common.exception.*;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.farm.entity.*;
import com.smartcattle.core_service.domain.farm.repository.FarmMembershipRepository;
import com.smartcattle.core_service.domain.farm.api.MembershipSessionAccess;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

@Component @RequiredArgsConstructor
public class TenantAccessPolicy {
    private final FarmMembershipRepository memberships;
    private final TenantContext context;
    private final MembershipSessionAccess sessions;
    private final EntityManager entities;

    @Transactional(readOnly = true)
    public FarmMembership require(UUID farmId, boolean ownerOnly) {
        return resolve(farmId, ownerOnly, false);
    }

    /** Caller acquired the farm lock; refresh the managed association before returning role/context to consumers. */
    @Transactional(readOnly = true)
    public FarmMembership requireCurrent(UUID farmId, boolean ownerOnly) {
        return resolve(farmId, ownerOnly, true);
    }

    private FarmMembership resolve(UUID farmId, boolean ownerOnly, boolean refresh) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof User user) || !user.isEnabled()) {
            throw new AppException(ErrorCode.UNAUTHORIZED);
        }
        var membership = memberships.findByFarmIdAndUserId(farmId, user.getId())
                .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
        if (refresh) entities.refresh(membership);
        sessions.require(farmId, user.getId());
        if (membership.getStatus() != FarmMembership.Status.ACTIVE
                || membership.getFarm().getStatus() != Farm.Status.ACTIVE
                || (ownerOnly && membership.getFarmRole() != FarmRole.FARM_OWNER)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        context.select(farmId, membership.getId(), membership.getFarmRole());
        return membership;
    }
}
