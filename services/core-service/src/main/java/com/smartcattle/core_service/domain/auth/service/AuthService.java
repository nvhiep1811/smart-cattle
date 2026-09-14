package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.dto.*;
import com.smartcattle.core_service.domain.auth.entity.RefreshToken;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.entity.WebAuthnCredential;
import com.smartcattle.core_service.domain.auth.repository.RefreshTokenRepository;
import com.smartcattle.core_service.domain.auth.repository.WebAuthnCredentialRepository;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.farm.dto.MembershipDto;
import com.smartcattle.core_service.domain.farm.repository.FarmMembershipRepository;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private static final long RESET_TOKEN_TTL_MINUTES = 15;

    private final UserRepository userRepository;
    private final WebAuthnCredentialRepository webAuthnCredentialRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordResetRedisService passwordResetRedisService;
    private final PasswordService passwordService;
    private final JwtService jwtService;
    private final FarmMembershipRepository memberships;
    private final PasswordResetDelivery resetDelivery;
    private final PasswordLoginThrottle passwordLoginThrottle;

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        request.setUsername(request.getUsername().trim());
        request.setEmail(request.getEmail().trim().toLowerCase(Locale.ROOT));
        if (userRepository.existsByUsername(request.getUsername())) {
            throw new AppException(ErrorCode.USERNAME_ALREADY_EXISTS);
        }
        if (userRepository.existsByEmail(request.getEmail())) {
            throw new AppException(ErrorCode.EMAIL_ALREADY_EXISTS);
        }

        User user = User.builder()
                .username(request.getUsername())
                .email(request.getEmail())
                .password(passwordService.encode(request.getPassword()))
                .displayName(request.getDisplayName() != null ? request.getDisplayName().trim() : request.getUsername())
                .enabled(true)
                .build();

        user = userRepository.save(user);

        return createAuthResponse(user);
    }

    @Transactional
    public AuthResponse passwordLogin(PasswordLoginRequest request) {
        return passwordLogin(request, null);
    }

    @Transactional
    public AuthResponse passwordLogin(PasswordLoginRequest request, HttpServletRequest httpRequest) {
        String identifier = request.getUsernameOrEmail().trim();
        passwordLoginThrottle.checkAllowed(identifier);
        User user = userRepository.findByUsernameOrEmail(identifier, identifier.toLowerCase(Locale.ROOT))
                .orElse(null);
        if (user != null) {
            passwordLoginThrottle.checkAllowedForAccount(user.getId());
        }

        if (user == null || !user.isEnabled()
                || !passwordService.matches(request.getPassword(), user.getPassword())) {
            passwordLoginThrottle.recordFailure(identifier);
            if (user != null) {
                passwordLoginThrottle.recordFailureForAccount(user.getId());
            }
            throw new AppException(ErrorCode.INVALID_CREDENTIALS);
        }

        passwordLoginThrottle.clear(identifier);
        passwordLoginThrottle.clearForAccount(user.getId());

        return createAuthResponse(user);
    }

    @Transactional
    public AuthResponse createAuthResponse(User user) {
        String accessToken = jwtService.generateToken(user);
        RefreshToken refreshToken = createRefreshToken(user);

        return AuthResponse.builder()
                .token(accessToken)
                .refreshToken(refreshToken.getToken())
                .tokenType("Bearer")
                .user(toUserDto(user))
                .build();
    }

    @Transactional
    public RefreshToken createRefreshToken(User user) {
        RefreshToken refreshToken = RefreshToken.builder()
                .user(user)
                .token(jwtService.generateRefreshTokenString())
                .expiryDate(Instant.now().plusMillis(jwtService.getJwtRefreshExpirationMs()))
                .revoked(false)
                .build();

        return refreshTokenRepository.save(refreshToken);
    }

    @Transactional
    public AuthResponse refreshToken(RefreshTokenRequest request) {
        RefreshToken refreshToken = refreshTokenRepository.findByToken(request.getRefreshToken())
                .orElseThrow(() -> new AppException(ErrorCode.REFRESH_TOKEN_INVALID));

        if (refreshToken.isRevoked()) {
            throw new AppException(ErrorCode.REFRESH_TOKEN_INVALID);
        }

        if (refreshToken.getExpiryDate().isBefore(Instant.now())) {
            refreshTokenRepository.delete(refreshToken);
            throw new AppException(ErrorCode.REFRESH_TOKEN_EXPIRED);
        }

        User user = refreshToken.getUser();
        if (!user.isEnabled()) {
            throw new AppException(ErrorCode.UNAUTHORIZED, "Account has been disabled. Please contact administrator.");
        }

        String newToken = jwtService.generateToken(user);

        // Refresh Token Rotation (OWASP Standard)
        refreshToken.setRevoked(true);
        refreshTokenRepository.save(refreshToken);
        RefreshToken newRefreshToken = createRefreshToken(user);

        return AuthResponse.builder()
                .token(newToken)
                .refreshToken(newRefreshToken.getToken())
                .tokenType("Bearer")
                .user(toUserDto(user))
                .build();
    }

    @Transactional
    public void logout(String refreshTokenStr) {
        if (refreshTokenStr != null && !refreshTokenStr.isBlank()) {
            refreshTokenRepository.deleteByToken(refreshTokenStr.trim());
        }
    }

    @Transactional
    public void logoutAll(User user) {
        user.setTokenVersion(user.getTokenVersion() + 1);
        userRepository.save(user);
        refreshTokenRepository.deleteByUser(user);
        log.info("Logged out user {} from all devices", user.getUsername());
    }

    @Transactional
    public void changePassword(User user, ChangePasswordRequest request) {
        if (!passwordService.matches(request.getOldPassword(), user.getPassword())) {
            throw new AppException(ErrorCode.INVALID_OLD_PASSWORD);
        }

        user.setPassword(passwordService.encode(request.getNewPassword()));
        user.setTokenVersion(user.getTokenVersion() + 1);
        userRepository.save(user);

        refreshTokenRepository.deleteByUser(user);
    }

    @Transactional
    public ForgotPasswordResponse forgotPassword(ForgotPasswordRequest request) {
        // Fail uniformly when delivery is not configured; never expose a reset secret in HTTP.
        if (!resetDelivery.available()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        String identifier = request.getEmailOrUsername().trim();
        User user = userRepository.findByUsernameOrEmail(identifier, identifier.toLowerCase(Locale.ROOT))
                .orElse(null);
        if (user != null && user.isEnabled()) {
            String token = UUID.randomUUID() + "-" + UUID.randomUUID();
            passwordResetRedisService.saveResetToken(token, user.getId(), RESET_TOKEN_TTL_MINUTES);
            try {
                CompletableFuture<Void> delivery = resetDelivery.send(user.getEmail(), token);
                if (delivery == null) {
                    invalidateResetToken(token, new IllegalStateException("Password reset delivery returned no completion signal"));
                } else {
                    delivery.whenComplete((ignored, failure) -> {
                        if (failure != null) invalidateResetToken(token, failure);
                    });
                }
            } catch (RuntimeException ex) {
                invalidateResetToken(token, ex);
            }
        }

        return ForgotPasswordResponse.builder()
                .message("If the account is eligible, password reset instructions will be sent to its email address.")
                .build();
    }

    private void invalidateResetToken(String token, Throwable failure) {
        try {
            passwordResetRedisService.consumeResetToken(token);
            log.warn("Password reset delivery failed; token invalidated: {}", failure.getMessage());
        } catch (RuntimeException cleanupFailure) {
            log.error("Password reset delivery failed and token cleanup also failed", cleanupFailure);
        }
    }

    @Transactional
    public void resetPassword(ResetPasswordRequest request) {
        passwordService.validateNewPassword(request.getNewPassword());
        String token = request.getResetToken().trim();
        UUID userId = passwordResetRedisService.consumeResetToken(token)
                .orElseThrow(() -> new AppException(ErrorCode.INVALID_RESET_TOKEN));

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));

        if (!user.isEnabled()) throw new AppException(ErrorCode.INVALID_RESET_TOKEN);
        user.setPassword(passwordService.encode(request.getNewPassword()));
        user.setTokenVersion(user.getTokenVersion() + 1);
        userRepository.save(user);

        // Revoke all active refresh sessions on all devices for safety
        refreshTokenRepository.deleteByUser(user);
        log.info("Password successfully reset via Redis token for user {}", user.getUsername());
    }

    @Transactional(readOnly = true)
    public List<WebAuthnCredentialDto> getWebAuthnCredentials(User user) {
        return webAuthnCredentialRepository.findByUser(user).stream()
                .map(cred -> WebAuthnCredentialDto.builder()
                        .id(cred.getId())
                        .credentialName(cred.getCredentialName())
                        .signatureCount(cred.getSignatureCount())
                        .createdAt(cred.getCreatedAt())
                        .build())
                .collect(Collectors.toList());
    }

    @Transactional
    public void deleteWebAuthnCredential(User user, UUID credentialId) {
        WebAuthnCredential credential = webAuthnCredentialRepository.findById(credentialId)
                .orElseThrow(() -> new AppException(ErrorCode.PASSKEY_NOT_FOUND));

        if (!credential.getUser().getId().equals(user.getId())) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }

        webAuthnCredentialRepository.delete(credential);
    }

    @Transactional(readOnly = true)
    public UserDto toUserDto(User user) {
        boolean hasPasskey = webAuthnCredentialRepository.existsByUser(user);
        return UserDto.builder()
                .id(user.getId())
                .username(user.getUsername())
                .email(user.getEmail())
                .displayName(user.getDisplayName())
                .hasPasskey(hasPasskey)
                .platformRole(user.getPlatformRole())
                .memberships(memberships.findByUserId(user.getId()).stream()
                        .map(MembershipDto::from).toList())
                .build();
    }

    @Transactional
    @Scheduled(cron = "0 0 3 * * ?")
    public void purgeExpiredRefreshTokens() {
        log.info("Starting scheduled purge of expired and revoked refresh tokens");
        refreshTokenRepository.deleteByExpiryDateBefore(Instant.now());
        refreshTokenRepository.deleteByRevokedTrue();
        log.info("Completed scheduled purge of refresh tokens");
    }
}
