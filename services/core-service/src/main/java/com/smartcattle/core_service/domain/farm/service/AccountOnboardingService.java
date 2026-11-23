package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.config.properties.FarmCreationProperties;
import com.smartcattle.core_service.domain.auth.api.AccountMemberships;
import com.smartcattle.core_service.domain.auth.api.OwnerAccountRegistration;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.farm.dto.AccountOnboardingDto;
import com.smartcattle.core_service.domain.farm.repository.FarmCreationRepository;
import com.smartcattle.core_service.domain.farm.spi.FarmFreeEligibility;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AccountOnboardingService {
    private final FarmCreationRepository creations;
    private final FarmCreationProperties properties;
    private final OwnerAccountRegistration registrations;
    private final AccountMemberships memberships;
    private final FarmFreeEligibility free;

    @Transactional(readOnly = true)
    public AccountOnboardingDto current() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof User user) || user.getId() == null) {
            throw new AppException(ErrorCode.UNAUTHORIZED);
        }
        var actor = creations.actor(user.getId());
        if (!actor.enabled() || actor.tokenVersion() != user.getTokenVersion()) throw new AppException(ErrorCode.UNAUTHORIZED);
        var eligibility = free.inspect(user.getId());
        long owned = creations.countOwned(user.getId());
        boolean ownerAccount = actor.platformRole() == null && actor.emailVerified()
                && (registrations.isVerifiedSelfRegistration(user.getId()) || eligibility.legacyOwner());
        boolean canCreate = properties.enabled() && free.activePolicy() && ownerAccount && owned < properties.maxOwnedFarms();
        return new AccountOnboardingDto(memberships.listForUser(user.getId()), canCreate,
                canCreate && eligibility.eligible(), eligibility.allocatedFarmId(), eligibility.legacyOwner(),
                owned, properties.maxOwnedFarms());
    }
}
