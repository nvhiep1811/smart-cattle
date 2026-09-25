package com.smartcattle.core_service.domain.farm.dto;

import jakarta.validation.constraints.*;

public record OnboardingRequest(
        @NotBlank @Pattern(regexp = "[A-Za-z0-9_.-]{3,50}") String username,
        @NotBlank @Email @Size(max = 150) String email,
        @NotBlank @Size(min = 8, max = 72) String password,
        @Size(max = 150) String displayName,
        @NotBlank @Size(max = 150) String farmName,
        @Size(max = 500) String address,
        String provinceCode,
        String countryCode) {
    public OnboardingRequest(String username, String email, String password, String displayName,
                             String farmName, String address) {
        this(username, email, password, displayName, farmName, address, null, null);
    }
    public OnboardingRequest(String username, String email, String password, String displayName,
                             String farmName, String address, String provinceCode) {
        this(username, email, password, displayName, farmName, address, provinceCode, null);
    }
}
