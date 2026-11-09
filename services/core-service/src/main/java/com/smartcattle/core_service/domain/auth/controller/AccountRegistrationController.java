package com.smartcattle.core_service.domain.auth.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.auth.dto.AccountRegistrationDtos.Confirm;
import com.smartcattle.core_service.domain.auth.dto.AccountRegistrationDtos.Register;
import com.smartcattle.core_service.domain.auth.dto.AccountRegistrationDtos.Resend;
import com.smartcattle.core_service.domain.auth.dto.AuthResponse;
import com.smartcattle.core_service.domain.auth.service.AccountRegistrationService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/auth/registrations")
@ConditionalOnProperty(prefix = "app.account-onboarding", name = "enabled", havingValue = "true")
public class AccountRegistrationController {
    private final AccountRegistrationService registrations;

    @PostMapping
    @RateLimit(limit = 3, durationSeconds = 900, keyPrefix = "rate_limit:account-registration:")
    public ResponseEntity<ApiResponse<Void>> register(@Valid @RequestBody Register request) {
        registrations.register(request);
        return pending();
    }

    @PostMapping("/verify")
    @RateLimit(limit = 10, durationSeconds = 60, keyPrefix = "rate_limit:account-verification:")
    public ApiResponse<AuthResponse> verify(@Valid @RequestBody Confirm request) {
        return ApiResponse.success("EMAIL_VERIFIED", "Email verified", registrations.confirm(request.token()));
    }

    @PostMapping("/resend")
    @RateLimit(limit = 3, durationSeconds = 900, keyPrefix = "rate_limit:account-verification-resend:")
    public ResponseEntity<ApiResponse<Void>> resend(@Valid @RequestBody Resend request) {
        registrations.resend(request.email());
        return pending();
    }

    private ResponseEntity<ApiResponse<Void>> pending() {
        return ResponseEntity.accepted().body(ApiResponse.success("EMAIL_VERIFICATION_REQUESTED",
                "If registration is available, verification instructions will be sent", null));
    }
}
