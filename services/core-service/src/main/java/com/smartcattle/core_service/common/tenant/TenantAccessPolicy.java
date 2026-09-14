package com.smartcattle.core_service.common.tenant;

import com.smartcattle.core_service.common.exception.*;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.farm.entity.*;
import com.smartcattle.core_service.domain.farm.repository.FarmMembershipRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

@Component @RequiredArgsConstructor
public class TenantAccessPolicy {
    private final FarmMembershipRepository memberships;
    private final TenantContext context;

    @Transactional(readOnly = true)
    public FarmMembership require(UUID farmId, boolean ownerOnly) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof User user) || !user.isEnabled()) {
            throw new AppException(ErrorCode.UNAUTHORIZED);
        }
        var membership = memberships.findByFarmIdAndUserId(farmId, user.getId())
                .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
        if (membership.getStatus() != FarmMembership.Status.ACTIVE
                || membership.getFarm().getStatus() != Farm.Status.ACTIVE
                || (ownerOnly && membership.getFarmRole() != FarmRole.FARM_OWNER)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        context.select(farmId, membership.getId(), membership.getFarmRole());
        return membership;
    }
}
