package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.domain.auth.dto.*;
import com.smartcattle.core_service.domain.auth.entity.*;
import com.smartcattle.core_service.domain.auth.repository.*;
import com.smartcattle.core_service.domain.farm.repository.FarmMembershipRepository;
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

@ExtendWith(MockitoExtension.class)
class AuthHardeningTest {
    @Mock UserRepository users;
    @Mock WebAuthnCredentialRepository credentials;
    @Mock RefreshTokenRepository refreshTokens;
    @Mock PasswordResetRedisService resetTokens;
    @Mock PasswordService passwords;
    @Mock JwtService jwt;
    @Mock FarmMembershipRepository memberships;
    @Mock PasswordResetDelivery resetDelivery;
    @Mock PasswordLoginThrottle passwordLoginThrottle;
    @InjectMocks AuthService service;

    @Test void resetRejectsOverlongUtf8PasswordBeforeConsumingTokenOrAccessingRepositories() {
        var realPasswords = new PasswordService();
        var resetService = new AuthService(users, credentials, refreshTokens, resetTokens,
                realPasswords, jwt, memberships, resetDelivery, passwordLoginThrottle);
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
                realPasswords, jwt, memberships, resetDelivery, passwordLoginThrottle);
        var user = User.builder().id(UUID.randomUUID()).enabled(true)
                .password("old-hash").tokenVersion(4).build();
        when(resetTokens.consumeResetToken("reset-token")).thenReturn(Optional.of(user.getId()));
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        var request = new ResetPasswordRequest();
        request.setResetToken("  reset-token  ");
        request.setNewPassword("ắ".repeat(24));

        resetService.resetPassword(request);

        assertThat(realPasswords.matches(request.getNewPassword(), user.getPassword())).isTrue();
        assertThat(user.getTokenVersion()).isEqualTo(5);
        var order = inOrder(resetTokens, users, refreshTokens);
        order.verify(resetTokens).consumeResetToken("reset-token");
        order.verify(users).findById(user.getId());
        order.verify(users).save(user);
        order.verify(refreshTokens).deleteByUser(user);
        verifyNoMoreInteractions(resetTokens, users, refreshTokens);
    }

    @Test void disabledUserCannotRefresh() {
        var user = User.builder().id(UUID.randomUUID()).enabled(false).build();
        var token = RefreshToken.builder().user(user).token("refresh").expiryDate(Instant.now().plusSeconds(600)).build();
        when(refreshTokens.findByToken("refresh")).thenReturn(Optional.of(token));
        var request = new RefreshTokenRequest(); request.setRefreshToken("refresh");
        assertThatThrownBy(() -> service.refreshToken(request)).isInstanceOf(AppException.class);
        verifyNoInteractions(jwt);
    }

    @Test void logoutAllInvalidatesAccessTokenVersion() {
        var user = User.builder().id(UUID.randomUUID()).build();
        service.logoutAll(user);
        assertThat(user.getTokenVersion()).isEqualTo(1);
    }

    @Test void changePasswordInvalidatesExistingAccessTokensAndRefreshSessions() {
        var user = User.builder().id(UUID.randomUUID()).password("old-hash").tokenVersion(4).build();
        var request = new ChangePasswordRequest("old-password", "new-password");
        when(passwords.matches("old-password", "old-hash")).thenReturn(true);
        when(passwords.encode("new-password")).thenReturn("new-hash");

        service.changePassword(user, request);

        assertThat(user.getPassword()).isEqualTo("new-hash");
        assertThat(user.getTokenVersion()).isEqualTo(5);
        verify(users).save(user);
        verify(refreshTokens).deleteByUser(user);
    }

    @Test void forgottenPasswordResponseNeverContainsResetSecretAndUnknownUserIsAccepted() {
        when(resetDelivery.available()).thenReturn(true);
        var request = new ForgotPasswordRequest(); request.setEmailOrUsername("missing");
        when(users.findByUsernameOrEmail("missing", "missing")).thenReturn(Optional.empty());
        var response = service.forgotPassword(request);
        assertThat(response.getMessage()).startsWith("If the account");
        verifyNoInteractions(resetTokens);
        verify(resetDelivery, never()).send(anyString(), anyString());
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
        verify(passwordLoginThrottle).checkAllowed("missing@example.com");
        verify(passwordLoginThrottle).recordFailure("missing@example.com");
    }

    @Test void resetDeliveryMustBeConfiguredBeforeUserLookup() {
        var request = new ForgotPasswordRequest(); request.setEmailOrUsername("any");
        assertThatThrownBy(() -> service.forgotPassword(request)).isInstanceOf(AppException.class);
        verifyNoInteractions(users, resetTokens);
    }
}
