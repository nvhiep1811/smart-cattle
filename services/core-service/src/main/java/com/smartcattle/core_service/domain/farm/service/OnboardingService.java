package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.domain.auth.dto.*;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.AuthService;
import com.smartcattle.core_service.domain.farm.dto.OnboardingRequest;
import com.smartcattle.core_service.domain.farm.entity.*;
import com.smartcattle.core_service.domain.farm.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service @RequiredArgsConstructor
public class OnboardingService {
    private final AuthService auth;
    private final UserRepository users;
    private final FarmRepository farms;
    private final FarmMembershipRepository memberships;
    private final DefaultSubscriptionRepository subscriptions;
    @Transactional
    public AuthResponse register(OnboardingRequest request) {
        var identity = new RegisterRequest();
        identity.setUsername(request.username());
        identity.setEmail(request.email());
        identity.setPassword(request.password());
        identity.setDisplayName(request.displayName());
        var response = auth.register(identity);
        var user = users.findById(response.getUser().getId()).orElseThrow();
        var farm = new Farm();
        farm.setName(request.farmName().trim());
        farm.setAddress(request.address() == null ? null : request.address().trim());
        farms.saveAndFlush(farm);
        var membership = new FarmMembership();
        membership.setFarm(farm);
        membership.setUser(user);
        membership.setFarmRole(FarmRole.FARM_OWNER);
        memberships.saveAndFlush(membership);
        subscriptions.enroll(farm.getId());
        response.setUser(auth.toUserDto(user));
        return response;
    }
}
