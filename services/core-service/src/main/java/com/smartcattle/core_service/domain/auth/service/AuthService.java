package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.dto.*;
import com.smartcattle.core_service.domain.auth.entity.RefreshToken;
import com.smartcattle.core_service.domain.auth.entity.Role;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.entity.UserCredential;
import com.smartcattle.core_service.domain.auth.repository.RefreshTokenRepository;
import com.smartcattle.core_service.domain.auth.repository.UserCredentialRepository;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private static final long RESET_TOKEN_TTL_MINUTES = 15;

    private final UserRepository userRepository;
    private final UserCredentialRepository userCredentialRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordResetRedisService passwordResetRedisService;
    private final PasswordService passwordService;
    private final JwtService jwtService;

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        if (userRepository.existsByUsername(request.getUsername())) {
            throw new AppException(ErrorCode.USERNAME_ALREADY_EXISTS);
        }
        if (userRepository.existsByEmail(request.getEmail())) {
            throw new AppException(ErrorCode.EMAIL_ALREADY_EXISTS);
        }

        // Strict Security Policy: All public self-registrations are assigned ROLE_WORKER unconditionally.
        // Higher roles (ROLE_VET, ROLE_FARM_MANAGER, ROLE_ADMIN) must be promoted by an Admin/Manager.
        User user = User.builder()
                .username(request.getUsername().trim())
                .email(request.getEmail().trim().toLowerCase())
                .password(passwordService.encode(request.getPassword()))
                .displayName(request.getDisplayName() != null && !request.getDisplayName().isBlank() ? request.getDisplayName() : request.getUsername())
                .role(Role.ROLE_WORKER)
                .enabled(true)
                .build();

        User savedUser = userRepository.save(user);
        return createAuthResponse(savedUser);
    }

    @Transactional
    public AuthResponse passwordLogin(PasswordLoginRequest request) {
        return passwordLogin(request, null);
    }

    @Transactional
    public AuthResponse passwordLogin(PasswordLoginRequest request, HttpServletRequest httpRequest) {
        String identifier = request.getUsernameOrEmail().trim();
        User user = userRepository.findByUsernameOrEmail(identifier, identifier)
                .orElseThrow(() -> new AppException(ErrorCode.INVALID_CREDENTIALS));

        if (!user.isEnabled()) {
            throw new AppException(ErrorCode.UNAUTHORIZED, "Account has been disabled. Please contact administrator.");
        }

        if (!passwordService.matches(request.getPassword(), user.getPassword())) {
            throw new AppException(ErrorCode.INVALID_CREDENTIALS);
        }

        String deviceId = request.getDeviceId() != null && !request.getDeviceId().isBlank()
                ? request.getDeviceId().trim()
                : (httpRequest != null ? httpRequest.getHeader("X-Device-Id") : null);

        if (deviceId != null && !deviceId.isBlank()) {
            userCredentialRepository.deleteByDeviceId(deviceId.trim());
        }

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
        refreshTokenRepository.deleteByUser(user);
        log.info("Logged out user {} from all devices", user.getUsername());
    }

    @Transactional
    public void changePassword(User user, ChangePasswordRequest request) {
        if (!passwordService.matches(request.getOldPassword(), user.getPassword())) {
            throw new AppException(ErrorCode.INVALID_OLD_PASSWORD);
        }

        user.setPassword(passwordService.encode(request.getNewPassword()));
        userRepository.save(user);

        refreshTokenRepository.deleteByUser(user);
    }

    @Transactional
    public ForgotPasswordResponse forgotPassword(ForgotPasswordRequest request) {
        String identifier = request.getEmailOrUsername().trim();
        User user = userRepository.findByUsernameOrEmail(identifier, identifier)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));

        // Generate 64-character secure reset token
        String resetTokenStr = UUID.randomUUID().toString() + "-" + UUID.randomUUID().toString();
        Instant expiryDate = Instant.now().plus(RESET_TOKEN_TTL_MINUTES, ChronoUnit.MINUTES);

        // Save into Redis with 15-minute TTL auto-expiration
        passwordResetRedisService.saveResetToken(resetTokenStr, user.getId(), RESET_TOKEN_TTL_MINUTES);

        return ForgotPasswordResponse.builder()
                .resetToken(resetTokenStr)
                .expiryDate(expiryDate)
                .message("Password reset token created successfully and stored in Redis (TTL: 15m).")
                .build();
    }

    @Transactional
    public void resetPassword(ResetPasswordRequest request) {
        String token = request.getResetToken().trim();
        UUID userId = passwordResetRedisService.consumeResetToken(token)
                .orElseThrow(() -> new AppException(ErrorCode.INVALID_RESET_TOKEN));

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));

        user.setPassword(passwordService.encode(request.getNewPassword()));
        userRepository.save(user);

        // Revoke all active refresh sessions on all devices for safety
        refreshTokenRepository.deleteByUser(user);
        log.info("Password successfully reset via Redis token for user {}", user.getUsername());
    }

    @Transactional(readOnly = true)
    public List<UserCredentialDto> getUserCredentials(User user) {
        return userCredentialRepository.findByUser(user).stream()
                .map(cred -> UserCredentialDto.builder()
                        .id(cred.getId())
                        .credentialName(cred.getCredentialName())
                        .signatureCount(cred.getSignatureCount())
                        .createdAt(cred.getCreatedAt())
                        .build())
                .collect(Collectors.toList());
    }

    @Transactional
    public void deleteUserCredential(User user, UUID credentialId) {
        UserCredential credential = userCredentialRepository.findById(credentialId)
                .orElseThrow(() -> new AppException(ErrorCode.PASSKEY_NOT_FOUND));

        if (!credential.getUser().getId().equals(user.getId())) {
            throw new AppException(ErrorCode.UNAUTHORIZED, "Unauthorized to delete this passkey");
        }

        userCredentialRepository.delete(credential);
    }

    @Transactional(readOnly = true)
    public UserDto toUserDto(User user) {
        boolean hasPasskey = userCredentialRepository.existsByUser(user);
        return UserDto.builder()
                .id(user.getId())
                .username(user.getUsername())
                .email(user.getEmail())
                .displayName(user.getDisplayName())
                .role(user.getRole() != null ? user.getRole() : Role.ROLE_WORKER)
                .hasPasskey(hasPasskey)
                .build();
    }

    @Transactional
    @org.springframework.scheduling.annotation.Scheduled(cron = "0 0 3 * * ?")
    public void purgeExpiredRefreshTokens() {
        log.info("Starting scheduled purge of expired and revoked refresh tokens");
        refreshTokenRepository.deleteByExpiryDateBefore(Instant.now());
        refreshTokenRepository.deleteByRevokedTrue();
        log.info("Completed scheduled purge of refresh tokens");
    }
}
