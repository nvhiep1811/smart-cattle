package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.farm.api.FarmBillingAccess;
import com.smartcattle.core_service.domain.farm.api.MembershipSessionAccess;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.farm.entity.Farm.Status;
import com.smartcattle.core_service.domain.farm.repository.FarmBillingAccessRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class FarmBillingAccessPolicy implements FarmBillingAccess {
    private final FarmBillingAccessRepository access;
    private final TenantContext context;
    private final MembershipSessionAccess sessions;

    @Override
    @Transactional(readOnly = true)
    public Status requireSubscriptionRead(UUID farmId) {
        if (farmId == null) throw new AppException(ErrorCode.INVALID_INPUT);
        User user = principal();
        var summary = access.authorizedSummary(farmId, user.getId(), user.getTokenVersion())
                .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
        sessions.require(farmId, user.getId());
        context.select(farmId, summary.membershipId(), summary.role());
        return summary.farmStatus();
    }

    @Override
    @Transactional(readOnly = true)
    public UUID require(UUID farmId) {
        User user = principal();
        authorize(farmId, user);
        return user.getId();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID lock(UUID farmId) {
        User user = principal();
        authorize(farmId, user);
        access.lockFarm(farmId);
        authorize(farmId, user); // Fresh membership/account/token checks after the row-lock wait.
        return user.getId();
    }

    @Override
    @Transactional(readOnly = true)
    public UUID requireForPaymentResolution(UUID farmId) {
        if (farmId == null) throw new AppException(ErrorCode.INVALID_INPUT);
        User user = principal();
        UUID membership = access.authorizedResolutionOwner(farmId, user.getId(), user.getTokenVersion())
                .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
        sessions.require(farmId, user.getId());
        context.select(farmId, membership, FarmRole.FARM_OWNER);
        return user.getId();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID lockForPaymentResolution(UUID farmId) {
        requireForPaymentResolution(farmId);
        access.lockFarm(farmId);
        return requireForPaymentResolution(farmId);
    }

    private void authorize(UUID farm, User user) {
        if (farm == null) throw new AppException(ErrorCode.INVALID_INPUT);
        UUID membership = access.authorizedMembership(farm, user.getId(), user.getTokenVersion())
                .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
        sessions.require(farm, user.getId());
        context.select(farm, membership, FarmRole.FARM_OWNER);
    }

    private User principal() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof User user) || !user.isEnabled() || user.getId() == null) {
            throw new AppException(ErrorCode.UNAUTHORIZED);
        }
        return user;
    }
}
