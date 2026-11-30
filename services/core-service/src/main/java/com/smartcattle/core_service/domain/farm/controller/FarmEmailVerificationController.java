package com.smartcattle.core_service.domain.farm.controller;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.auth.api.AuthCookieTransport;
import com.smartcattle.core_service.domain.auth.dto.AuthResponse;
import com.smartcattle.core_service.domain.farm.service.FarmEmailVerificationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/auth/email/verification")
@RequiredArgsConstructor
@Slf4j
public class FarmEmailVerificationController {
    private final FarmEmailVerificationService verification;
    private final AuthCookieTransport cookieTransport;

    @RateLimit(limit = 10, durationSeconds = 60)
    @PostMapping("/confirm")
    public ResponseEntity<ApiResponse<AuthResponse>> confirm(
            @Valid @RequestBody ConfirmRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        boolean remember = cookieTransport.isRememberRequested(httpRequest);
        AuthResponse session = verification.confirm(request.token(), remember);
        AuthResponse payload = cookieTransport.writeNewSession(httpRequest, httpResponse, session, remember);
        return ResponseEntity.ok(ApiResponse.success("EMAIL_VERIFIED", "Email verified", payload));
    }

    @RateLimit(limit = 3, durationSeconds = 900)
    @PostMapping("/resend")
    public ResponseEntity<ApiResponse<Void>> resend(@Valid @RequestBody ResendRequest request) {
        try {
            verification.resend(request.email());
        } catch (RuntimeException failure) {
            // Do not let a queue outage distinguish pending from unknown email addresses.
            log.warn("Email verification resend could not be queued: {}", failure.getClass().getSimpleName());
        }
        return ResponseEntity.ok(ApiResponse.success("EMAIL_VERIFICATION_REQUESTED",
                "If a registration is pending, a new email will be sent", null));
    }

    public record ConfirmRequest(@NotBlank String token) { }
    public record ResendRequest(@NotBlank @Email String email) { }
}
