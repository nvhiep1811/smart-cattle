package com.smartcattle.core_service.domain.auth.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.dto.PasskeyReauthenticationRequest;
import com.smartcattle.core_service.domain.auth.dto.PasskeyReauthenticationResponse;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PasskeyReauthenticationServiceTest {
    @Mock
    UserRepository users;
    @Mock
    PasswordService passwords;
    @Mock
    PasswordLoginThrottle throttle;
    @Mock
    StringRedisTemplate redis;
    @Mock
    ValueOperations<String, String> values;
    @Spy
    ObjectMapper json = new ObjectMapper();
    @InjectMocks
    PasskeyReauthenticationService service;

    private final Map<String, String> proofSessions = new ConcurrentHashMap<>();
    private User owner;

    @BeforeEach
    void setUp() {
        owner = User.builder().id(java.util.UUID.randomUUID()).username("owner").enabled(true)
                .password("encoded").tokenVersion(7).build();
        lenient().when(redis.opsForValue()).thenReturn(values);
        lenient().doAnswer(invocation -> {
            proofSessions.put(invocation.getArgument(0), invocation.getArgument(1));
            return null;
        }).when(values).set(anyString(), anyString(), eq(Duration.ofMinutes(5)));
        lenient().when(values.getAndDelete(anyString()))
                .thenAnswer(invocation -> proofSessions.remove(invocation.getArgument(0)));
        lenient().when(users.findById(owner.getId())).thenReturn(Optional.of(owner));
    }

    @Test
    void validPasswordIssuesShortLivedOpaqueProofBoundToCurrentAccountVersion() throws Exception {
        when(passwords.matches("correct horse", "encoded")).thenReturn(true);
        var request = new PasskeyReauthenticationRequest("correct horse");

        var response = service.reauthenticate(owner, request);

        assertThat(response.getProof()).isNotBlank();
        assertThat(response.getProof()).hasSizeGreaterThan(32);
        assertThat(response.getExpiresAt()).isAfter(Instant.now());
        assertThat(proofSessions).hasSize(1);
        String stored = proofSessions.values().iterator().next();
        var session = json.readValue(stored, PasskeyReauthenticationService.ReauthenticationSession.class);
        assertThat(session.userId()).isEqualTo(owner.getId());
        assertThat(session.tokenVersion()).isEqualTo(owner.getTokenVersion());
        verify(values).set(anyString(), eq(stored), eq(Duration.ofMinutes(5)));
    }

    @Test
    void proofIsConsumedOnceAndCannotBeReplayed() {
        var issued = issueProof();

        PasskeyReauthenticationService.ReauthenticationContext firstUse = service.consume(owner, issued.getProof());

        assertThat(firstUse.authenticatedAt()).isNotNull();
        assertThatThrownBy(() -> service.consume(owner, issued.getProof()))
                .isInstanceOfSatisfying(AppException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.PASSKEY_REGISTRATION_FAILED));
    }

    @Test
    void staleProofIsRejectedEvenIfRedisEntryHasNotExpiredYet() throws Exception {
        var issued = issueProof();
        String key = proofSessions.keySet().iterator().next();
        proofSessions.put(key, json.writeValueAsString(new PasskeyReauthenticationService.ReauthenticationSession(
                owner.getId(), owner.getTokenVersion(), Instant.now().minus(Duration.ofMinutes(6)).toEpochMilli())));

        assertThatThrownBy(() -> service.consume(owner, issued.getProof()))
                .isInstanceOfSatisfying(AppException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.PASSKEY_REGISTRATION_FAILED));
    }

    @Test
    void proofIsInvalidAfterAccountTokenVersionChanges() {
        var issued = issueProof();
        User changed = User.builder().id(owner.getId()).enabled(true).tokenVersion(owner.getTokenVersion() + 1).build();
        when(users.findById(owner.getId())).thenReturn(Optional.of(changed));

        assertThatThrownBy(() -> service.consume(owner, issued.getProof()))
                .isInstanceOfSatisfying(AppException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.PASSKEY_REGISTRATION_FAILED));
    }

    @Test
    void invalidPasswordNeverCreatesAProof() {
        when(passwords.matches("wrong", "encoded")).thenReturn(false);

        assertThatThrownBy(() -> service.reauthenticate(owner, new PasskeyReauthenticationRequest("wrong")))
                .isInstanceOfSatisfying(AppException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.INVALID_CREDENTIALS));
        verifyNoInteractions(values);
    }

    private PasskeyReauthenticationResponse issueProof() {
        when(passwords.matches("correct horse", "encoded")).thenReturn(true);
        return service.reauthenticate(owner, new PasskeyReauthenticationRequest("correct horse"));
    }
}
