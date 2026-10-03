package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.domain.farm.dto.OnboardingPendingResponse;
import com.smartcattle.core_service.domain.farm.dto.OnboardingRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service @RequiredArgsConstructor
public class OnboardingService {
    private final FarmEmailVerificationService verification;

    public OnboardingPendingResponse register(OnboardingRequest request) {
        return verification.register(request);
    }
}
