package com.smartcattle.core_service.domain.farm.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.farm.dto.AccountOnboardingDto;
import com.smartcattle.core_service.domain.farm.service.AccountOnboardingService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.account-onboarding", name = "enabled", havingValue = "true")
public class AccountOnboardingController {
    private final AccountOnboardingService onboarding;

    @GetMapping("/account/onboarding")
    @RateLimit(limit = 60, durationSeconds = 60, actorScoped = true, keyPrefix = "rate_limit:account-onboarding:")
    public ApiResponse<AccountOnboardingDto> current() {
        return ApiResponse.success("SUCCESS", "Account onboarding state retrieved", onboarding.current());
    }
}
