package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.api.AccountMemberships;
import com.smartcattle.core_service.domain.auth.dto.ChangePasswordRequest;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.RefreshTokenRepository;
import com.smartcattle.core_service.domain.auth.repository.MailboxProofRepository;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.repository.WebAuthnCredentialRepository;
import com.smartcattle.core_service.domain.business_tool.service.HumanApprovalAuthenticationProvider;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Real password service/account policy; only external Redis, persistence and delivery are doubled.
 * The Redis double models counter responses, not Lua atomicity/expiry (separate Redis regression tests).
 */
class ChangePasswordThrottleTest {
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final UserRepository users = mock(UserRepository.class);
    private final RefreshTokenRepository sessions = mock(RefreshTokenRepository.class);
    private final AuthEmailNotices notices = mock(AuthEmailNotices.class);
    private final EntityManager entities = mock(EntityManager.class);
    private final PasswordService passwords = spy(new PasswordService());
    private final PasswordLoginThrottle throttle = new PasswordLoginThrottle(redis);
    private final Map<String, Long> counters = new HashMap<>();
    private final User actor = User.builder().id(UUID.randomUUID()).username("farmer")
            .email("farmer@example.invalid").tokenVersion(7).build();
    private AuthService auth;
    private int rowLocks;

    @BeforeEach void setUp() {
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenAnswer(call -> {
            RedisScript<?> script = call.getArgument(0);
            List<String> keys = call.getArgument(1);
            String key = keys.getFirst();
            return script.getResultType() == String.class
                    ? Long.toString(counters.getOrDefault(key, 0L)) : counters.merge(key, 1L, Long::sum);
        });
        when(redis.delete(anyString())).thenAnswer(call -> counters.remove(call.getArgument(0)) != null);
        actor.setPassword(passwords.encode("Original-password-1"));
        when(users.findById(actor.getId())).thenReturn(Optional.of(actor));
        doAnswer(call -> {
            rowLocks++;
            return null;
        }).when(entities).refresh(actor, LockModeType.PESSIMISTIC_WRITE);
        when(users.findByUsernameOrEmail(anyString(), anyString())).thenReturn(Optional.of(actor));
        auth = new AuthService(users, mock(WebAuthnCredentialRepository.class), sessions,
                mock(PasswordResetRedisService.class), passwords, mock(JwtService.class), mock(AccountMemberships.class),
                mock(PasswordResetDelivery.class), throttle, notices, entities,
                mock(MailboxProofRepository.class), null);
    }

    @Test void fifthWrongOldPasswordBlocksTheNextAttemptBeforeRowLockAndBcrypt() {
        wrongOldPasswords(5);
        int locksBefore = rowLocks;

        assertError(ErrorCode.TOO_MANY_REQUESTS, () -> change("Original-password-1", "Replacement-password-2"));

        assertThat(rowLocks).isEqualTo(locksBefore);
        verify(passwords, never()).matches("Original-password-1", actor.getPassword());
        assertThat(passwords.matches("Original-password-1", actor.getPassword())).isTrue();
        assertThat(actor.getTokenVersion()).isEqualTo(7);
        verify(users, never()).save(any());
        verifyNoInteractions(sessions, notices);
    }

    @Test void successfulChangeRevokesSessionsBumpsVersionAndClearsOnlyTheAccountBucket() {
        wrongOldPasswords(4);
        throttle.recordFailure("unrelated@example.invalid");

        change("Original-password-1", "Replacement-password-2");

        assertThat(passwords.matches("Replacement-password-2", actor.getPassword())).isTrue();
        assertThat(passwords.matches("Original-password-1", actor.getPassword())).isFalse();
        assertThat(actor.getTokenVersion()).isEqualTo(8);
        verify(users).save(actor);
        verify(sessions).deleteByUser(actor);
        verify(notices).securityEvent(actor, "PASSWORD_CHANGED");
        // One new failure after success must not re-lock an account carrying four old failures.
        throttle.recordFailureForAccount(actor.getId());
        assertThatCode(() -> throttle.checkAllowedForAccount(actor.getId())).doesNotThrowAnyException();
        for (int i = 0; i < 4; i++) throttle.recordFailure("unrelated@example.invalid");
        assertError(ErrorCode.TOO_MANY_REQUESTS, () -> throttle.checkAllowed("unrelated@example.invalid"));
    }

    @Test void samePasswordRejectionDoesNotClearAccumulatedWrongOldFailures() {
        wrongOldPasswords(4);
        assertError(ErrorCode.INVALID_INPUT, () -> change("Original-password-1", "Original-password-1"));
        wrongOldPasswords(1);
        assertError(ErrorCode.TOO_MANY_REQUESTS, () -> change("Original-password-1", "Replacement-password-2"));
        assertThat(actor.getTokenVersion()).isEqualTo(7);
        verifyNoInteractions(sessions, notices);
    }

    @Test void invalidNewPasswordDoesNotClearAccumulatedWrongOldFailures() {
        wrongOldPasswords(4);
        assertError(ErrorCode.INVALID_INPUT, () -> change("Original-password-1", "é".repeat(37)));
        wrongOldPasswords(1);
        assertError(ErrorCode.TOO_MANY_REQUESTS, () -> change("Original-password-1", "Replacement-password-2"));
        assertThat(actor.getTokenVersion()).isEqualTo(7);
        verifyNoInteractions(sessions, notices);
    }

    @Test void failuresRecordedWhileWaitingForTheUserLockStillBlockCredentialChecks() {
        doAnswer(call -> {
            for (int i = 0; i < 5; i++) throttle.recordFailureForAccount(actor.getId());
            return null;
        }).when(entities).refresh(actor, LockModeType.PESSIMISTIC_WRITE);

        assertError(ErrorCode.TOO_MANY_REQUESTS, () -> change("Original-password-1", "Replacement-password-2"));

        verify(passwords, never()).matches(anyString(), anyString());
        assertThat(actor.getTokenVersion()).isEqualTo(7);
        verifyNoInteractions(sessions, notices);
    }

    @Test void redisOutageRejectsChangeBeforeRowLockOrCredentialMutation() {
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenThrow(new RedisConnectionFailureException("private fixture unavailable"));

        assertError(ErrorCode.SERVICE_UNAVAILABLE, () -> change("Original-password-1", "Replacement-password-2"));

        assertThat(rowLocks).isZero();
        assertThat(actor.getTokenVersion()).isEqualTo(7);
        verifyNoInteractions(sessions, notices);
    }

    @Test void persistenceFailureDoesNotClearTheExistingAccountWindow() {
        for (int i = 0; i < 4; i++) throttle.recordFailureForAccount(actor.getId());
        doThrow(new IllegalStateException("owned persistence fixture")).when(users).save(actor);

        assertThatThrownBy(() -> change("Original-password-1", "Replacement-password-2"))
                .isInstanceOf(IllegalStateException.class);

        throttle.recordFailureForAccount(actor.getId());
        assertError(ErrorCode.TOO_MANY_REQUESTS, () -> throttle.checkAllowedForAccount(actor.getId()));
        verifyNoInteractions(sessions, notices);
    }

    @Test void browserProviderAlreadyEnforcesAccountLockoutAcrossUsernameAndEmailAliases() {
        var provider = new HumanApprovalAuthenticationProvider(auth);
        for (int i = 0; i < 5; i++) {
            String alias = i % 2 == 0 ? actor.getUsername() : actor.getEmail();
            assertThatThrownBy(() -> provider.authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated(alias, "wrong-password")))
                    .isInstanceOf(BadCredentialsException.class);
        }

        // Neither identifier alone reached five failures; this is the shared account bucket.
        assertError(ErrorCode.TOO_MANY_REQUESTS, () -> throttle.checkAllowedForAccount(actor.getId()));
        assertThatCode(() -> throttle.checkAllowed(actor.getUsername())).doesNotThrowAnyException();
        assertThatCode(() -> throttle.checkAllowed(actor.getEmail())).doesNotThrowAnyException();
        assertThat(rowLocks).isZero();
        verifyNoInteractions(sessions, notices);
    }

    @Test void browserFailuresAlsoBlockChangePasswordWithoutAnotherCredentialCheck() {
        for (int i = 0; i < 5; i++) throttle.recordFailureForAccount(actor.getId());
        assertError(ErrorCode.TOO_MANY_REQUESTS, () -> change("Original-password-1", "Replacement-password-2"));
        assertThat(rowLocks).isZero();
        verify(passwords, never()).matches(anyString(), anyString());
    }

    private void wrongOldPasswords(int count) {
        for (int i = 0; i < count; i++)
            assertError(ErrorCode.INVALID_OLD_PASSWORD, () -> change("wrong-old-password", "Replacement-password-2"));
    }
    private void change(String oldPassword, String newPassword) {
        auth.changePassword(actor, new ChangePasswordRequest(oldPassword, newPassword));
    }
    private void assertError(ErrorCode code, Runnable operation) {
        assertThatThrownBy(operation::run).isInstanceOfSatisfying(AppException.class,
                failure -> assertThat(failure.getErrorCode()).isEqualTo(code));
    }
}
