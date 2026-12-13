package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.config.properties.AccountOnboardingProperties;
import com.smartcattle.core_service.config.properties.FarmCreationProperties;
import com.smartcattle.core_service.domain.farm.dto.OnboardingPendingResponse;
import com.smartcattle.core_service.domain.farm.dto.OnboardingRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service @RequiredArgsConstructor
public class OnboardingService {
    private final FarmEmailVerificationService verification;

    private final AccountOnboardingProperties accounts;
    private final FarmCreationProperties farms;

    public void requireEnabled() {
        if (!accounts.enabled() || !farms.enabled()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
    }

    public OnboardingPendingResponse register(OnboardingRequest request) {
        requireEnabled();
        return verification.register(request);
    }
}
