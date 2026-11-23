package com.smartcattle.core_service.domain.auth.controller;

import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.dto.*;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.service.AuthService;
import com.smartcattle.core_service.domain.auth.service.PasskeyReauthenticationService;
import com.smartcattle.core_service.domain.auth.service.PasskeyService;
import com.yubico.webauthn.exception.AssertionFailedException;
import com.yubico.webauthn.exception.RegistrationFailedException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

@Slf4j
@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final PasskeyService passkeyService;
    private final PasskeyReauthenticationService passkeyReauthenticationService;

    @RateLimit(limit = 5, durationSeconds = 60)
    @PostMapping("/login")
    public ResponseEntity<ApiResponse<AuthResponse>> login(@Valid @RequestBody PasswordLoginRequest request, HttpServletRequest httpRequest) {
        AuthResponse response = authService.passwordLogin(request, httpRequest);
        return ResponseEntity.ok(ApiResponse.success(
                ErrorCode.AUTH_LOGIN_SUCCESS.getCode(),
                ErrorCode.AUTH_LOGIN_SUCCESS.getDefaultMessage(),
                response
        ));
    }

    @PostMapping("/refresh")
    public ResponseEntity<ApiResponse<AuthResponse>> refreshToken(@Valid @RequestBody RefreshTokenRequest request) {
        AuthResponse response = authService.refreshToken(request);
        return ResponseEntity.ok(ApiResponse.success(
                ErrorCode.REFRESH_TOKEN_SUCCESS.getCode(),
                ErrorCode.REFRESH_TOKEN_SUCCESS.getDefaultMessage(),
                response
        ));
    }

    @PostMapping("/logout")
    public ResponseEntity<ApiResponse<Void>> logout(@RequestBody(required = false) RefreshTokenRequest request) {
        if (request != null && request.getRefreshToken() != null) {
            authService.logout(request.getRefreshToken());
        }
        return ResponseEntity.ok(ApiResponse.success(
                ErrorCode.AUTH_LOGOUT_SUCCESS.getCode(),
                ErrorCode.AUTH_LOGOUT_SUCCESS.getDefaultMessage(),
                null
        ));
    }

    @PreAuthorize("isAuthenticated()")
    @PostMapping("/logout-all")
    public ResponseEntity<ApiResponse<Void>> logoutAll(@AuthenticationPrincipal User currentUser) {
        User user = getAuthenticatedUser(currentUser);
        authService.logoutAll(user);
        return ResponseEntity.ok(ApiResponse.success(
                ErrorCode.AUTH_LOGOUT_ALL_SUCCESS.getCode(),
                ErrorCode.AUTH_LOGOUT_ALL_SUCCESS.getDefaultMessage(),
                null
        ));
    }

    @PreAuthorize("isAuthenticated()")
    @RateLimit(limit = 5, durationSeconds = 60, actorScoped = true, keyPrefix = "rate_limit:change-password:")
    @PostMapping("/change-password")
    public ResponseEntity<ApiResponse<Void>> changePassword(
            @AuthenticationPrincipal User currentUser,
            @Valid @RequestBody ChangePasswordRequest request) {
        User user = getAuthenticatedUser(currentUser);
        authService.changePassword(user, request);
        return ResponseEntity.ok(ApiResponse.success(
                ErrorCode.PASSWORD_CHANGE_SUCCESS.getCode(),
                ErrorCode.PASSWORD_CHANGE_SUCCESS.getDefaultMessage(),
                null
        ));
    }

    @RateLimit(limit = 3, durationSeconds = 900)
    @PostMapping("/forgot-password")
    public ResponseEntity<ApiResponse<ForgotPasswordResponse>> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
        ForgotPasswordResponse response = authService.forgotPassword(request);
        return ResponseEntity.ok(ApiResponse.success(
                ErrorCode.FORGOT_PASSWORD_SUCCESS.getCode(),
                ErrorCode.FORGOT_PASSWORD_SUCCESS.getDefaultMessage(),
                response
        ));
    }

    // Owner-handed worker codes are short enough to be typed, so guesses are bounded per client.
    @RateLimit(limit = 10, durationSeconds = 900, keyPrefix = "rate_limit:reset-password:")
    @PostMapping("/reset-password")
    public ResponseEntity<ApiResponse<Void>> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        authService.resetPassword(request);
        return ResponseEntity.ok(ApiResponse.success(
                ErrorCode.RESET_PASSWORD_SUCCESS.getCode(),
                ErrorCode.RESET_PASSWORD_SUCCESS.getDefaultMessage(),
                null
        ));
    }

    @PreAuthorize("isAuthenticated()")
    @RateLimit(limit = 5, durationSeconds = 60, keyPrefix = "rate_limit:passkey-reauth:")
    @PostMapping("/passkey/reauthenticate")
    public ResponseEntity<ApiResponse<PasskeyReauthenticationResponse>> reauthenticateForPasskey(
            @AuthenticationPrincipal User currentUser,
            @Valid @RequestBody PasskeyReauthenticationRequest request) {
        User user = getAuthenticatedUser(currentUser);
        PasskeyReauthenticationResponse response = passkeyReauthenticationService.reauthenticate(user, request);
        return ResponseEntity.ok(ApiResponse.success(
                ErrorCode.PASSKEY_REAUTH_SUCCESS.getCode(),
                ErrorCode.PASSKEY_REAUTH_SUCCESS.getDefaultMessage(),
                response
        ));
    }

    @PreAuthorize("isAuthenticated()")
    @PostMapping("/passkey/register-options")
    public ResponseEntity<ApiResponse<PasskeyRegisterOptionsResponse>> getRegisterOptions(
            @AuthenticationPrincipal User currentUser,
            @RequestHeader("X-Passkey-Reauth-Proof") String reauthenticationProof,
            HttpServletRequest httpRequest) {
        User user = getAuthenticatedUser(currentUser);
        PasskeyReauthenticationService.ReauthenticationContext reauthentication =
                passkeyReauthenticationService.consume(user, reauthenticationProof);
        PasskeyRegisterOptionsResponse options = passkeyService.createRegistrationOptions(user, httpRequest,
                reauthentication.authenticatedAt(), reauthentication.tokenVersion());
        return ResponseEntity.ok(ApiResponse.success(
                ErrorCode.PASSKEY_REGISTER_OPTIONS_SUCCESS.getCode(),
                ErrorCode.PASSKEY_REGISTER_OPTIONS_SUCCESS.getDefaultMessage(),
                options
        ));
    }

    @PreAuthorize("isAuthenticated()")
    @PostMapping("/passkey/register-verify")
    public ResponseEntity<ApiResponse<UserDto>> verifyRegister(
            @AuthenticationPrincipal User currentUser,
            @Valid @RequestBody PasskeyRegisterVerifyRequest request,
            HttpServletRequest httpRequest) throws RegistrationFailedException, IOException {
        User user = getAuthenticatedUser(currentUser);
        passkeyService.verifyRegistration(request, httpRequest);
        UserDto updatedUser = authService.toUserDto(user);
        return ResponseEntity.ok(ApiResponse.success(
                ErrorCode.PASSKEY_REGISTER_SUCCESS.getCode(),
                ErrorCode.PASSKEY_REGISTER_SUCCESS.getDefaultMessage(),
                updatedUser
        ));
    }

    @RateLimit(limit = 10, durationSeconds = 60, keyPrefix = "rate_limit:passkey-login-options:")
    @PostMapping("/passkey/login-options")
    public ResponseEntity<ApiResponse<PasskeyLoginOptionsResponse>> getLoginOptions(
            @RequestBody(required = false) PasskeyLoginOptionsRequest request,
            HttpServletRequest httpRequest) {
        PasskeyLoginOptionsResponse response = passkeyService.createLoginOptions(request, httpRequest);
        return ResponseEntity.ok(ApiResponse.success(
                ErrorCode.PASSKEY_LOGIN_OPTIONS_SUCCESS.getCode(),
                ErrorCode.PASSKEY_LOGIN_OPTIONS_SUCCESS.getDefaultMessage(),
                response
        ));
    }

    @PostMapping("/passkey/login-verify")
    public ResponseEntity<ApiResponse<AuthResponse>> verifyLogin(
            @Valid @RequestBody PasskeyLoginVerifyRequest request,
            HttpServletRequest httpRequest) throws AssertionFailedException, IOException {
        User user = passkeyService.verifyLogin(request, httpRequest);
        AuthResponse response = authService.createAuthResponse(user);
        return ResponseEntity.ok(ApiResponse.success(
                ErrorCode.PASSKEY_LOGIN_SUCCESS.getCode(),
                ErrorCode.PASSKEY_LOGIN_SUCCESS.getDefaultMessage(),
                response
        ));
    }

    @PreAuthorize("isAuthenticated()")
    @GetMapping("/passkey/list")
    public ResponseEntity<ApiResponse<List<WebAuthnCredentialDto>>> listPasskeys(@AuthenticationPrincipal User currentUser) {
        User user = getAuthenticatedUser(currentUser);
        List<WebAuthnCredentialDto> credentials = authService.getWebAuthnCredentials(user);
        return ResponseEntity.ok(ApiResponse.success(
                ErrorCode.PASSKEY_LIST_SUCCESS.getCode(),
                ErrorCode.PASSKEY_LIST_SUCCESS.getDefaultMessage(),
                credentials
        ));
    }

    @PreAuthorize("isAuthenticated()")
    @DeleteMapping("/passkey/{id}")
    public ResponseEntity<ApiResponse<Void>> deletePasskey(
            @AuthenticationPrincipal User currentUser,
            @PathVariable("id") UUID credentialId) {
        User user = getAuthenticatedUser(currentUser);
        authService.deleteWebAuthnCredential(user, credentialId);
        return ResponseEntity.ok(ApiResponse.success(
                ErrorCode.PASSKEY_DELETE_SUCCESS.getCode(),
                ErrorCode.PASSKEY_DELETE_SUCCESS.getDefaultMessage(),
                null
        ));
    }

    @PreAuthorize("isAuthenticated()")
    @GetMapping("/me")
    public ResponseEntity<ApiResponse<UserDto>> getCurrentUser(@AuthenticationPrincipal User currentUser) {
        User user = getAuthenticatedUser(currentUser);
        return ResponseEntity.ok(ApiResponse.success(
                ErrorCode.USER_PROFILE_SUCCESS.getCode(),
                ErrorCode.USER_PROFILE_SUCCESS.getDefaultMessage(),
                authService.toUserDto(user)
        ));
    }

    private User getAuthenticatedUser(User currentUser) {
        if (currentUser == null) {
            throw new AppException(ErrorCode.UNAUTHORIZED);
        }
        return currentUser;
    }
}
