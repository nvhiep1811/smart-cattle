package com.smartcattle.core_service.domain.farm.dto;

public record OnboardingPendingResponse(String status) {
    public static OnboardingPendingResponse emailVerificationRequired() {
        return new OnboardingPendingResponse("EMAIL_VERIFICATION_REQUIRED");
    }
}
