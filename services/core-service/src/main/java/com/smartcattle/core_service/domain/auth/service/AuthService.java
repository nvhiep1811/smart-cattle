package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.phone.PhoneNumbers;
import com.smartcattle.core_service.domain.auth.dto.*;
import com.smartcattle.core_service.domain.auth.entity.RefreshToken;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.entity.WebAuthnCredential;
import com.smartcattle.core_service.domain.auth.repository.RefreshTokenRepository;
import com.smartcattle.core_service.domain.auth.repository.WebAuthnCredentialRepository;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.repository.MailboxProofRepository;
import com.smartcattle.core_service.domain.auth.api.AccountMemberships;
import com.smartcattle.core_service.domain.auth.api.AuthWorkerPasswordResets;
import com.smartcattle.core_service.domain.auth.api.VerifiedAccountSessions;
import com.smartcattle.core_service.domain.auth.api.AccountSessionRevocation;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService implements VerifiedAccountSessions, AccountSessionRevocation {

    private static final long RESET_TOKEN_TTL_MINUTES = 15;

    private final UserRepository userRepository;
    private final WebAuthnCredentialRepository webAuthnCredentialRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordResetRedisService passwordResetRedisService;
    private final PasswordService passwordService;
    private final JwtService jwtService;
    private final AccountMemberships memberships;
    private final PasswordResetDelivery resetDelivery;
    private final PasswordLoginThrottle passwordLoginThrottle;
    private final AuthEmailNotices emailNotices;
    private final EntityManager entities;
    private final MailboxProofRepository mailboxProofs;
    private final AuthWorkerPasswordResets.Authorization workerResets;
    private final SessionDeviceReader sessionDevices;

    public record RefreshedSession(AuthResponse response, boolean persistent) {}

    @Transactional
    public AuthResponse passwordLogin(PasswordLoginRequest request) {
        return passwordLogin(request, null, true);
    }

    @Transactional
    public AuthResponse passwordLogin(PasswordLoginRequest request, HttpServletRequest httpRequest) {
        return passwordLogin(request, httpRequest, true);
    }

    @Transactional
    public AuthResponse passwordLogin(PasswordLoginRequest request, HttpServletRequest httpRequest, boolean persistent) {
        return createAuthResponse(verifyPassword(request), persistent);
    }

    /** Shared password/lockout policy for human OAuth login; does not issue application tokens. */
    @Transactional
    public AuthenticatedIdentity authenticatePassword(PasswordLoginRequest request) {
        User user = verifyPassword(request);
        User locked = lockUserForUpdate(user.getId());
        if (!locked.isEnabled() || !locked.isEmailVerified()
                || !passwordService.matches(request.getPassword(), locked.getPassword())) {
            throw new AppException(ErrorCode.INVALID_CREDENTIALS);
        }
        locked.setAuthenticationGeneration(Math.incrementExact(locked.getAuthenticationGeneration()));
        return new AuthenticatedIdentity(locked.getId(), locked.getTokenVersion(), locked.getAuthenticationGeneration());
    }

    /**
     * What a login was typed as, read the way accounts are stored: a field worker's login is their phone in national
     * form (0912345678), so "+84 912 345 678" or "0912.345.678" reads as it — unless an account is named exactly as
     * typed. The throttle counts the read form, so writing one number differently does not get more tries.
     */
    private String loginIdentifier(String typed) {
        return PhoneNumbers.vnMobile(typed)
                .filter(national -> !national.equals(typed))
                .filter(national -> userRepository.findByUsernameOrEmail(typed, typed.toLowerCase(Locale.ROOT)).isEmpty())
                .orElse(typed);
    }

    private User verifyPassword(PasswordLoginRequest request) {
        String identifier = loginIdentifier(request.getUsernameOrEmail().trim());
        User user = userRepository.findByUsernameOrEmail(identifier, identifier.toLowerCase(Locale.ROOT))
                .orElse(null);
        var budget = passwordLoginThrottle.loginBudget(identifier, user);
        passwordLoginThrottle.checkLogin(budget);

        if (user == null || !user.isEnabled() || !user.isEmailVerified()
                || !passwordService.matches(request.getPassword(), user.getPassword())) {
            passwordLoginThrottle.failedLogin(budget);
            throw new AppException(ErrorCode.INVALID_CREDENTIALS);
        }

        passwordLoginThrottle.successfulLogin(budget);

        return user;
    }

    @Transactional
    public AuthResponse createAuthResponse(User user) {
        return createAuthResponse(user, true);
    }

    @Transactional
    public AuthResponse createAuthResponse(User user, boolean persistent) {
        long verifiedVersion = user.getTokenVersion();
        User currentUser = lockUserForUpdate(user.getId());
        if (!currentUser.isEnabled() || !currentUser.isEmailVerified() || currentUser.getTokenVersion() != verifiedVersion)
            throw new AppException(ErrorCode.INVALID_CREDENTIALS);
        long generation = Math.incrementExact(currentUser.getAuthenticationGeneration());
        currentUser.setAuthenticationGeneration(generation);
        String accessToken = jwtService.generateToken(currentUser, generation);
        String refreshToken = createRefreshToken(currentUser, UUID.randomUUID(), generation, persistent, Instant.now());

        return AuthResponse.builder()
                .token(accessToken)
                .refreshToken(refreshToken)
                .tokenType("Bearer")
                .user(toUserDto(currentUser))
                .build();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public AuthResponse issue(UUID verifiedUserId) {
        return issue(verifiedUserId, true);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public AuthResponse issue(UUID verifiedUserId, boolean persistent) {
        User user = userRepository.findById(verifiedUserId)
                .orElseThrow(() -> new AppException(ErrorCode.INVALID_CREDENTIALS));
        AuthResponse response = createAuthResponse(user, persistent);
        response.setUser(toUserDto(user));
        return response;
    }

    @Transactional
    public String createRefreshToken(User user) {
        return createRefreshToken(user, UUID.randomUUID(), 0, true, Instant.now());
    }

    private String createRefreshToken(User user, UUID familyId, long generation, boolean persistent, Instant signedInAt) {
        String raw = jwtService.generateRefreshTokenString();
        SessionDevice device = sessionDevices.current();
        RefreshToken refreshToken = RefreshToken.builder()
                .user(user)
                .token(AccountVerificationTokens.hash("app-refresh", raw))
                .expiryDate(Instant.now().plusMillis(jwtService.getJwtRefreshExpirationMs()))
                .tokenVersion(user.getTokenVersion())
                .authenticationGeneration(generation)
                .familyId(familyId)
                .revoked(false)
                .persistent(persistent)
                .signedInAt(signedInAt)
                .userAgent(device.userAgent())
                .ipPrefix(device.ipPrefix())
                .build();

        refreshTokenRepository.save(refreshToken);
        return raw;
    }

    @Transactional(noRollbackFor = AppException.class)
    public AuthResponse refreshToken(RefreshTokenRequest request) {
        return refreshSession(request.getRefreshToken()).response();
    }

    @Transactional(noRollbackFor = AppException.class)
    public RefreshedSession refreshSession(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank() || rawRefreshToken.length() > 256) {
            throw new AppException(ErrorCode.REFRESH_TOKEN_INVALID);
        }
        String digest = AccountVerificationTokens.hash("app-refresh", rawRefreshToken);
        UUID userId = refreshTokenRepository.findUserIdByToken(digest)
                .orElseThrow(() -> new AppException(ErrorCode.REFRESH_TOKEN_INVALID));
        User user = lockUserForUpdate(userId);
        RefreshToken refreshToken = refreshTokenRepository.findByToken(digest)
                .orElseThrow(() -> new AppException(ErrorCode.REFRESH_TOKEN_INVALID));

        if (refreshToken.isRevoked()) {
            refreshTokenRepository.revokeActiveFamily(refreshToken.getFamilyId());
            throw new AppException(ErrorCode.REFRESH_TOKEN_INVALID);
        }

        if (!refreshToken.getUser().getId().equals(user.getId())
                || refreshToken.getTokenVersion() != user.getTokenVersion()) {
            throw new AppException(ErrorCode.REFRESH_TOKEN_INVALID);
        }

        if (!refreshToken.getExpiryDate().isAfter(Instant.now())) {
            refreshTokenRepository.delete(refreshToken);
            throw new AppException(ErrorCode.REFRESH_TOKEN_EXPIRED);
        }

        if (!user.isEnabled() || !user.isEmailVerified()) {
            throw new AppException(ErrorCode.UNAUTHORIZED, "Account has been disabled. Please contact administrator.");
        }

        String newToken = jwtService.generateToken(user, refreshToken.getAuthenticationGeneration());
        boolean persistent = refreshToken.isPersistent();

        // Refresh Token Rotation (OWASP Standard); inherit persistent flag across the session family.
        refreshToken.setRevoked(true);
        refreshTokenRepository.save(refreshToken);
        String newRefreshToken = createRefreshToken(
                user, refreshToken.getFamilyId(), refreshToken.getAuthenticationGeneration(), persistent,
                refreshToken.getSignedInAt() != null ? refreshToken.getSignedInAt() : refreshToken.getCreatedAt());

        AuthResponse response = AuthResponse.builder()
                .token(newToken)
                .refreshToken(newRefreshToken)
                .tokenType("Bearer")
                .user(toUserDto(user))
                .build();
        return new RefreshedSession(response, persistent);
    }

    @Transactional
    public void logout(String refreshTokenStr) {
        if (refreshTokenStr == null || refreshTokenStr.isBlank() || refreshTokenStr.length() > 256) return;

        String token = AccountVerificationTokens.hash("app-refresh", refreshTokenStr.trim());
        UUID userId = refreshTokenRepository.findUserIdByToken(token).orElse(null);
        if (userId == null) return;

        lockUserForUpdate(userId);
        RefreshToken refreshToken = refreshTokenRepository.findByToken(token).orElse(null);
        if (refreshToken != null) {
            refreshTokenRepository.revokeActiveFamily(refreshToken.getFamilyId());
        }
    }

    @Override
    @Transactional
    public void revokeAll(User user) {
        logoutAll(user);
    }

    @Transactional
    public void logoutAll(User user) {
        User currentUser = lockUserForUpdate(user.getId());
        currentUser.setTokenVersion(currentUser.getTokenVersion() + 1);
        userRepository.save(currentUser);
        refreshTokenRepository.deleteByUser(currentUser);
        log.info("Logged out user {} from all devices", currentUser.getUsername());
    }

    @Transactional
    public void changePassword(User user, ChangePasswordRequest request) {
        passwordLoginThrottle.checkAllowedForAccount(user.getId());
        passwordService.validateNewPassword(request.getNewPassword());
        User currentUser = lockUserForUpdate(user.getId());
        passwordLoginThrottle.checkAllowedForAccount(currentUser.getId());
        if (!passwordService.matches(request.getOldPassword(), currentUser.getPassword())) {
            passwordLoginThrottle.recordFailureForAccount(currentUser.getId());
            throw new AppException(ErrorCode.INVALID_OLD_PASSWORD);
        }
        if (passwordService.matches(request.getNewPassword(), currentUser.getPassword())) {
            throw new AppException(ErrorCode.INVALID_INPUT, "New password must differ from the current password");
        }

        currentUser.setPassword(passwordService.encode(request.getNewPassword()));
        currentUser.setTokenVersion(currentUser.getTokenVersion() + 1);
        userRepository.save(currentUser);

        refreshTokenRepository.deleteByUser(currentUser);
        emailNotices.securityEvent(currentUser, "PASSWORD_CHANGED");
        passwordLoginThrottle.clearForAccount(currentUser.getId());
    }

    @Transactional
    public ForgotPasswordResponse forgotPassword(ForgotPasswordRequest request) {
        // Fail uniformly when delivery is not configured; never expose a reset secret in HTTP.
        if (!resetDelivery.available()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        String identifier = loginIdentifier(request.getEmailOrUsername().trim());
        User user = userRepository.findByUsernameOrEmail(identifier, identifier.toLowerCase(Locale.ROOT))
                .orElse(null);
        if (user != null) user = lockUserForUpdate(user.getId());
        // Employers cannot use an unproved, provisioned mailbox to reset a Worker's shared identity.
        // Unknown legacy identities keep their pre-existing recovery contract; activation/emailVerified is not proof.
        if (user != null && user.isEnabled() && user.getEmail() != null
                && (!mailboxProofs.workerProvisioned(user.getId()) || mailboxProofs.verified(user.getId()))) {
            String token = UUID.randomUUID() + "-" + UUID.randomUUID();
            Instant expiresAt = Instant.now().plusSeconds(RESET_TOKEN_TTL_MINUTES * 60);
            passwordResetRedisService.saveResetToken(token, user.getId(), user.getPassword(), RESET_TOKEN_TTL_MINUTES);
            try {
                // A Super Admin's link opens the admin console; everyone else keeps the owner-portal link.
                CompletableFuture<Void> delivery = user.getPlatformRole()
                        == com.smartcattle.core_service.domain.auth.entity.PlatformRole.SUPER_ADMIN
                        ? resetDelivery.sendToPlatformAdministrator(user.getEmail(), token, expiresAt)
                        : resetDelivery.send(user.getEmail(), token, expiresAt);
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
            log.warn("Password reset delivery failed; token invalidated");
        } catch (RuntimeException cleanupFailure) {
            log.error("Password reset delivery failed and token cleanup also failed");
        }
    }

    @Transactional
    public void resetPassword(ResetPasswordRequest request) {
        passwordService.validateNewPassword(request.getNewPassword());
        String token = request.getResetToken().trim();
        // A worker code typed from the owner's screen may carry dashes, spaces or lower case; emailed tokens never
        // reduce to 12 letters/digits, so they are left as they are.
        String compact = token.replaceAll("[\\s-]", "");
        PasswordResetRedisService.WorkerCode worker = null;
        UUID userId;
        if (compact.matches("[A-Za-z0-9]{12}")) {
            token = compact.toUpperCase(Locale.ROOT);
            worker = passwordResetRedisService.workerCode(token, false)
                    .orElseThrow(() -> new AppException(ErrorCode.INVALID_RESET_TOKEN));
            userId = worker.credential().userId();
            workerResets.lockForRedemption(worker.scope(), worker.issuer(), userId, worker.tokenVersion());
        } else {
            userId = passwordResetRedisService.getUserIdByResetToken(token)
                    .orElseThrow(() -> new AppException(ErrorCode.INVALID_RESET_TOKEN));
        }
        User user = lockUserForUpdate(userId);

        if (!user.isEnabled()) throw new AppException(ErrorCode.INVALID_RESET_TOKEN);
        // Re-read and consume only after the locks: replacement, expiration and concurrent use must win.
        var capability = (worker == null ? passwordResetRedisService.consumeResetToken(token)
                : passwordResetRedisService.workerCode(token, true).filter(worker::equals)
                        .map(PasswordResetRedisService.WorkerCode::credential))
                .orElseThrow(() -> new AppException(ErrorCode.INVALID_RESET_TOKEN));
        if (!userId.equals(capability.userId()) || !capability.matchesCredential(user.getPassword()))
            throw new AppException(ErrorCode.INVALID_RESET_TOKEN);
        user.setPassword(passwordService.encode(request.getNewPassword()));
        user.setTokenVersion(user.getTokenVersion() + 1);
        userRepository.save(user);

        // Revoke all active refresh sessions on all devices for safety
        refreshTokenRepository.deleteByUser(user);
        passwordLoginThrottle.clearForAccount(user.getId());
        emailNotices.passwordReset(user);
        log.info("Password successfully reset via Redis token for user {}", user.getUsername());
    }

    private User lockUserForUpdate(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        // A prior lookup may cache an older @Version before another device logs in.
        // Refresh and lock together; a locking query first would reject that stale version.
        // All account mutations in this service occur after this boundary.
        entities.refresh(user, LockModeType.PESSIMISTIC_WRITE);
        return user;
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
        emailNotices.securityEvent(credential.getUser(), "PASSKEY_REMOVED");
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
                .locale(userRepository.findLocale(user.getId()).orElse(null))
                .memberships(memberships.listForUser(user.getId()))
                .build();
    }

    @Transactional
    @Scheduled(cron = "0 0 3 * * ?")
    public void purgeExpiredRefreshTokens() {
        log.info("Starting scheduled purge of expired refresh tokens");
        refreshTokenRepository.deleteByExpiryDateBefore(Instant.now());
        log.info("Completed scheduled purge of refresh tokens");
    }
}
