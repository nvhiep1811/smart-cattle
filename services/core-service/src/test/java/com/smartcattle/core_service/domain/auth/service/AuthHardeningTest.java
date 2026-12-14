package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.domain.auth.dto.*;
import com.smartcattle.core_service.domain.auth.entity.*;
import com.smartcattle.core_service.domain.auth.repository.*;
import com.smartcattle.core_service.domain.auth.api.AccountMemberships;
import com.smartcattle.core_service.common.exception.AppException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.smartcattle.core_service.common.exception.ErrorCode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import com.smartcattle.core_service.domain.auth.service.PasswordResetRedisService.ResetToken;

@ExtendWith(MockitoExtension.class)
class AuthHardeningTest {
    @Mock UserRepository users;
    @Mock WebAuthnCredentialRepository credentials;
    @Mock RefreshTokenRepository refreshTokens;
    @Mock PasswordResetRedisService resetTokens;
    @Mock PasswordService passwords;
    @Mock JwtService jwt;
    @Mock AccountMemberships memberships;
    @Mock PasswordResetDelivery resetDelivery;
    @Mock PasswordLoginThrottle passwordLoginThrottle;
    @Mock AuthEmailNotices emailNotices;
    @Mock EntityManager entities;
    @Mock MailboxProofRepository mailboxProofs;
    @Spy SessionDeviceReader sessionDevices = new SessionDeviceReader(null);
    @InjectMocks AuthService service;

    @Test void resetRejectsOverlongUtf8PasswordBeforeConsumingTokenOrAccessingRepositories() {
        var realPasswords = new PasswordService();
        var resetService = new AuthService(users, credentials, refreshTokens, resetTokens,
                realPasswords, jwt, memberships, resetDelivery, passwordLoginThrottle, emailNotices, entities, mailboxProofs, null, new SessionDeviceReader(null));
        var request = new ResetPasswordRequest();
        request.setResetToken("reset-token");
        request.setNewPassword("ắ".repeat(30));

        assertThatThrownBy(() -> resetService.resetPassword(request))
                .isInstanceOfSatisfying(AppException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(
                                ErrorCode.INVALID_INPUT));
        verifyNoInteractions(resetTokens, users, refreshTokens, credentials);
    }

    @Test void resetAcceptsUtf8PasswordAtByteLimitAndRevokesExistingSessions() {
        var realPasswords = new PasswordService();
        var resetService = new AuthService(users, credentials, refreshTokens, resetTokens,
                realPasswords, jwt, memberships, resetDelivery, passwordLoginThrottle, emailNotices, entities, mailboxProofs, null, new SessionDeviceReader(null));
        var user = User.builder().id(UUID.randomUUID()).enabled(true)
                .password("old-hash").tokenVersion(4).build();
        when(resetTokens.getUserIdByResetToken("reset-token")).thenReturn(Optional.of(user.getId()));
        when(resetTokens.consumeResetToken("reset-token"))
                .thenReturn(Optional.of(ResetToken.forCredential(user.getId(), user.getPassword())));
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        var request = new ResetPasswordRequest();
        request.setResetToken("  reset-token  ");
        request.setNewPassword("ắ".repeat(24));

        resetService.resetPassword(request);

        assertThat(realPasswords.matches(request.getNewPassword(), user.getPassword())).isTrue();
        assertThat(user.getTokenVersion()).isEqualTo(5);
        var order = inOrder(resetTokens, users, entities, refreshTokens);
        order.verify(resetTokens).getUserIdByResetToken("reset-token");
        order.verify(users).findById(user.getId());
        order.verify(entities).refresh(user, LockModeType.PESSIMISTIC_WRITE);
        order.verify(resetTokens).consumeResetToken("reset-token");
        order.verify(users).save(user);
        order.verify(refreshTokens).deleteByUser(user);
        verifyNoMoreInteractions(resetTokens, users, refreshTokens);
    }

    @Test void disabledUserCannotRefresh() {
        var user = User.builder().id(UUID.randomUUID()).enabled(false).build();
        var token = RefreshToken.builder().user(user).token("refresh").expiryDate(Instant.now().plusSeconds(600)).build();
        when(refreshTokens.findUserIdByToken(AccountVerificationTokens.hash("app-refresh", "refresh"))).thenReturn(Optional.of(user.getId()));
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        when(refreshTokens.findByToken(AccountVerificationTokens.hash("app-refresh", "refresh"))).thenReturn(Optional.of(token));
        var request = new RefreshTokenRequest(); request.setRefreshToken("refresh");
        assertThatThrownBy(() -> service.refreshToken(request)).isInstanceOf(AppException.class);
        verifyNoInteractions(jwt);
    }

    @Test void refreshRejectsTokenIssuedBeforeUserRevocationVersion() {
        var user = User.builder().id(UUID.randomUUID()).enabled(true).tokenVersion(5).build();
        var token = RefreshToken.builder().user(user).token("refresh")
                .tokenVersion(4).expiryDate(Instant.now().plusSeconds(600)).build();
        when(refreshTokens.findUserIdByToken(AccountVerificationTokens.hash("app-refresh", "refresh"))).thenReturn(Optional.of(user.getId()));
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        when(refreshTokens.findByToken(AccountVerificationTokens.hash("app-refresh", "refresh"))).thenReturn(Optional.of(token));
        var request = new RefreshTokenRequest(); request.setRefreshToken("refresh");

        assertThatThrownBy(() -> service.refreshToken(request))
                .isInstanceOfSatisfying(AppException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.REFRESH_TOKEN_INVALID));
        verifyNoInteractions(jwt);
    }

    @Test void refreshAtCurrentUserVersionRotatesSessionAndKeepsVersion() {
        var user = User.builder().id(UUID.randomUUID()).enabled(true).tokenVersion(6).authenticationGeneration(99).build();
        var token = RefreshToken.builder().user(user).token("refresh-v6")
                .tokenVersion(6).authenticationGeneration(7).expiryDate(Instant.now().plusSeconds(600)).build();
        when(refreshTokens.findUserIdByToken(AccountVerificationTokens.hash("app-refresh", "refresh-v6"))).thenReturn(Optional.of(user.getId()));
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        when(refreshTokens.findByToken(AccountVerificationTokens.hash("app-refresh", "refresh-v6"))).thenReturn(Optional.of(token));
        when(jwt.generateToken(user, 7)).thenReturn("access-v6");
        when(jwt.generateRefreshTokenString()).thenReturn("rotated-v6");
        when(jwt.getJwtRefreshExpirationMs()).thenReturn(60_000L);
        when(refreshTokens.save(any(RefreshToken.class))).thenAnswer(invocation -> invocation.getArgument(0));
        var request = new RefreshTokenRequest(); request.setRefreshToken("refresh-v6");

        var response = service.refreshToken(request);

        assertThat(response.getToken()).isEqualTo("access-v6");
        assertThat(response.getRefreshToken()).isEqualTo("rotated-v6");
        var replacement = ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokens, times(2)).save(replacement.capture());
        assertThat(replacement.getAllValues().getLast().getTokenVersion()).isEqualTo(6);
        assertThat(replacement.getAllValues().getLast().getAuthenticationGeneration()).isEqualTo(7);
        assertThat(replacement.getAllValues().getLast().getFamilyId()).isEqualTo(token.getFamilyId());
        assertThat(token.isRevoked()).isTrue();
    }

    @Test void logoutAllInvalidatesAccessTokenVersion() {
        var user = User.builder().id(UUID.randomUUID()).build();
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        service.logoutAll(user);
        assertThat(user.getTokenVersion()).isEqualTo(1);
        verify(refreshTokens).deleteByUser(user);
    }

    @Test void rejectedPasswordChangeDoesNotScheduleEmail() {
        var user = User.builder().id(UUID.randomUUID()).password("old-hash").build();
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        assertThatThrownBy(() -> service.changePassword(user,
                new ChangePasswordRequest("wrong", "NewPrivatePass123!")))
                .isInstanceOf(AppException.class);
        verifyNoInteractions(emailNotices);
    }

    @Test void changePasswordInvalidatesExistingAccessTokensAndRefreshSessions() {
        var user = User.builder().id(UUID.randomUUID()).password("old-hash").tokenVersion(4).build();
        var request = new ChangePasswordRequest("old-password", "new-password");
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        when(passwords.matches("old-password", "old-hash")).thenReturn(true);
        when(passwords.encode("new-password")).thenReturn("new-hash");

        service.changePassword(user, request);

        assertThat(user.getPassword()).isEqualTo("new-hash");
        assertThat(user.getTokenVersion()).isEqualTo(5);
        verify(users).save(user);
        verify(refreshTokens).deleteByUser(user);
        verify(emailNotices).securityEvent(user, "PASSWORD_CHANGED");
    }

    @Test void newRefreshTokenCapturesCurrentUserTokenVersion() {
        var user = User.builder().id(UUID.randomUUID()).tokenVersion(6).build();
        when(jwt.generateRefreshTokenString()).thenReturn("refresh-v6");
        when(jwt.getJwtRefreshExpirationMs()).thenReturn(60_000L);
        when(refreshTokens.save(any(RefreshToken.class))).thenAnswer(invocation -> invocation.getArgument(0));

        String bearer = service.createRefreshToken(user);
        var captured = ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokens).save(captured.capture());
        RefreshToken created = captured.getValue();
        assertThat(created.getToken()).isEqualTo(AccountVerificationTokens.hash("app-refresh", bearer));

        assertThat(created.getTokenVersion()).isEqualTo(6);
        assertThat(created.getFamilyId()).isNotNull();
    }

    @Test void replayingRevokedRefreshTokenRevokesItsFamily() {
        UUID familyId = UUID.randomUUID();
        var user = User.builder().id(UUID.randomUUID()).enabled(true).tokenVersion(6).build();
        var token = RefreshToken.builder().user(user).token("replayed")
                .familyId(familyId).revoked(true)
                .expiryDate(Instant.now().plusSeconds(600)).build();
        when(refreshTokens.findUserIdByToken(AccountVerificationTokens.hash("app-refresh", "replayed"))).thenReturn(Optional.of(user.getId()));
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        when(refreshTokens.findByToken(AccountVerificationTokens.hash("app-refresh", "replayed"))).thenReturn(Optional.of(token));
        var request = new RefreshTokenRequest(); request.setRefreshToken("replayed");

        assertThatThrownBy(() -> service.refreshToken(request))
                .isInstanceOfSatisfying(AppException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.REFRESH_TOKEN_INVALID));
        verify(refreshTokens).revokeActiveFamily(familyId);
        verifyNoInteractions(jwt);
    }

    @Test void forgottenPasswordResponseNeverContainsResetSecretAndUnknownUserIsAccepted() {
        when(resetDelivery.available()).thenReturn(true);
        var request = new ForgotPasswordRequest(); request.setEmailOrUsername("missing");
        when(users.findByUsernameOrEmail("missing", "missing")).thenReturn(Optional.empty());
        var response = service.forgotPassword(request);
        assertThat(response.getMessage()).startsWith("If the account");
        verifyNoInteractions(resetTokens);
        verify(resetDelivery, never()).send(anyString(), anyString(), any(Instant.class));
    }

    @Test void passwordLoginUsesAccountThrottleAndDoesNotRevealUnknownAccountState() {
        var request = new PasswordLoginRequest();
        request.setUsernameOrEmail("missing@example.com");
        request.setPassword("wrong-password");
        when(users.findByUsernameOrEmail("missing@example.com", "missing@example.com"))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.passwordLogin(request))
                .isInstanceOfSatisfying(AppException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_CREDENTIALS));
        verify(passwordLoginThrottle).loginBudget("missing@example.com", null);
    }

    @Test void resetDeliveryMustBeConfiguredBeforeUserLookup() {
        var request = new ForgotPasswordRequest(); request.setEmailOrUsername("any");
        assertThatThrownBy(() -> service.forgotPassword(request)).isInstanceOf(AppException.class);
        verifyNoInteractions(users, resetTokens);
    }
}
