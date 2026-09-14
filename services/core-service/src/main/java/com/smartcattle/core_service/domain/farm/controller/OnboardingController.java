package com.smartcattle.core_service.domain.farm.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.auth.dto.AuthResponse;
import com.smartcattle.core_service.domain.farm.dto.OnboardingRequest;
import com.smartcattle.core_service.domain.farm.service.OnboardingService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/onboarding") @RequiredArgsConstructor
public class OnboardingController {
    private final OnboardingService service;
    @PostMapping("/farms") @RateLimit(limit = 10, durationSeconds = 60)
    public ResponseEntity<ApiResponse<AuthResponse>> register(@Valid @RequestBody OnboardingRequest request) {
        return ResponseEntity.status(201).body(ApiResponse.success("AUTH_REGISTER_SUCCESS", "Farm registered", service.register(request)));
    }
}
