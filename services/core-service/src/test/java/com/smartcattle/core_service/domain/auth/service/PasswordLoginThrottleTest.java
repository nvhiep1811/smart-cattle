package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.common.aspect.TrustedClientIpResolver;
import com.smartcattle.core_service.config.properties.RateLimitProperties;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PasswordLoginThrottleTest {

    @Mock StringRedisTemplate redis;
    @Mock ValueOperations<String, String> values;

    private PasswordLoginThrottle throttle;

    @BeforeEach
    void setUp() {
        // Legacy counter tests use value operations; atomic boundary tests must not use them.
        lenient().when(redis.opsForValue()).thenReturn(values);
        throttle = new PasswordLoginThrottle(redis, new TrustedClientIpResolver(new RateLimitProperties("")));
    }

    @Test
    void normalizesAndHashesIdentifierWithoutPuttingRawAccountDataInRedisKey() {
        when(redis.execute(any(RedisScript.class), anyList(), eq("900000"))).thenReturn("0");

        throttle.checkAllowed("  Farmer@Example.com ");

        ArgumentCaptor<List<String>> keys = ArgumentCaptor.captor();
        verify(redis).execute(any(RedisScript.class), keys.capture(), eq("900000"));
        assertThat(keys.getValue()).hasSize(1);
        assertThat(keys.getValue().getFirst()).startsWith("auth:password-failures:");
        assertThat(keys.getValue().getFirst()).doesNotContain("Farmer", "Example.com", "@");
    }

    @Test
    void blocksAtFailureThresholdAndClearsTheSameIdentifierBucket() {
        when(redis.execute(any(RedisScript.class), anyList(), eq("900000"))).thenReturn("5");

        assertThatThrownBy(() -> throttle.checkAllowed("user@example.com"))
                .isInstanceOfSatisfying(AppException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TOO_MANY_REQUESTS));

        throttle.clear(" USER@example.com ");

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(redis).delete(key.capture());
        verify(redis).execute(any(RedisScript.class), eq(List.of(key.getValue())), eq("900000"));
        assertThat(key.getValue()).startsWith("auth:password-failures:");
        assertThat(key.getValue()).doesNotContain("USER", "example.com", "@");
    }

    @Test
    void recordsFailureWithAWindowedRedisCounter() {
        when(redis.execute(any(RedisScript.class), anyList(), eq("900000"))).thenReturn(1L);

        throttle.recordFailure("user@example.com");

        ArgumentCaptor<List<String>> keys = ArgumentCaptor.captor();
        verify(redis).execute(any(RedisScript.class), keys.capture(), eq("900000"));
        assertThat(keys.getValue()).hasSize(1);
        assertThat(keys.getValue().getFirst()).matches("auth:password-failures:[a-f0-9]{64}");
        verifyNoInteractions(values);
        verifyNoMoreInteractions(redis);
    }

    @Test
    void failsClosedWhenRedisIsUnavailable() {
        when(redis.execute(any(RedisScript.class), anyList(), eq("900000")))
                .thenThrow(new RedisConnectionFailureException("Redis is down"));

        assertThatThrownBy(() -> throttle.checkAllowed("user@example.com"))
                .isInstanceOfSatisfying(AppException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }

    @Test
    void failsClosedWhenRecordingFailureCannotReachRedis() {
        when(redis.execute(any(RedisScript.class), anyList(), eq("900000")))
                .thenThrow(new RedisConnectionFailureException("Redis is down"));

        assertThatThrownBy(() -> throttle.recordFailure("user@example.com"))
                .isInstanceOfSatisfying(AppException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }

    @Test
    void failsClosedWhenRecordingFailureReturnsNoResult() {
        when(redis.execute(any(RedisScript.class), anyList(), eq("900000"))).thenReturn(null);

        assertThatThrownBy(() -> throttle.recordFailure("user@example.com"))
                .isInstanceOfSatisfying(AppException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }

    @Test
    void failsClosedWhenStoredCounterIsMalformed() {
        when(redis.execute(any(RedisScript.class), anyList(), eq("900000"))).thenReturn("not-a-count");

        assertThatThrownBy(() -> throttle.checkAllowed("user@example.com"))
                .isInstanceOfSatisfying(AppException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }

    @Test
    void recordsFailureWithOneAtomicScriptAndNoSeparateIncrementOrExpiry() {
        // Keep the pre-fix path executable so RED identifies the missing atomic operation,
        // rather than failing because an unstubbed legacy increment returned null.
        lenient().when(values.increment(anyString())).thenReturn(1L);
        lenient().doReturn(1L).when(redis).execute(any(RedisScript.class), anyList(), eq("900000"));

        assertThatCode(() -> throttle.recordFailure("user@example.com")).doesNotThrowAnyException();

        ArgumentCaptor<List<String>> keys = ArgumentCaptor.captor();
        verify(redis).execute(any(RedisScript.class), keys.capture(), eq("900000"));
        assertThat(keys.getValue()).hasSize(1);
        assertThat(keys.getValue().getFirst()).matches("auth:password-failures:[a-f0-9]{64}");
        verify(values, never()).increment(anyString());
        verify(redis, never()).expire(anyString(), any(Duration.class));
        verifyNoInteractions(values);
        verifyNoMoreInteractions(redis);
    }

    @Test
    void checksAlreadyBlockedIdentifierWithOneAtomicRecoveryScript() {
        lenient().when(values.get(anyString())).thenReturn("5");
        lenient().doReturn("5").when(redis).execute(any(RedisScript.class), anyList(), eq("900000"));

        assertThatThrownBy(() -> throttle.checkAllowed("user@example.com"))
                .isInstanceOfSatisfying(AppException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TOO_MANY_REQUESTS));

        ArgumentCaptor<List<String>> keys = ArgumentCaptor.captor();
        verify(redis).execute(any(RedisScript.class), keys.capture(), eq("900000"));
        assertThat(keys.getValue()).hasSize(1);
        assertThat(keys.getValue().getFirst()).matches("auth:password-failures:[a-f0-9]{64}");
        verify(values, never()).increment(anyString());
        verify(redis, never()).expire(anyString(), any(Duration.class));
        verifyNoInteractions(values);
        verifyNoMoreInteractions(redis);
    }

    @Test
    void checksAlreadyBlockedAccountWithOneAtomicRecoveryScript() {
        lenient().when(values.get(anyString())).thenReturn("5");
        lenient().doReturn("5").when(redis).execute(any(RedisScript.class), anyList(), eq("900000"));

        assertThatThrownBy(() -> throttle.checkAllowedForAccount(UUID.randomUUID()))
                .isInstanceOfSatisfying(AppException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TOO_MANY_REQUESTS));

        ArgumentCaptor<List<String>> keys = ArgumentCaptor.captor();
        verify(redis).execute(any(RedisScript.class), keys.capture(), eq("900000"));
        assertThat(keys.getValue()).hasSize(1);
        verify(values, never()).increment(anyString());
        verify(redis, never()).expire(anyString(), any(Duration.class));
        verifyNoInteractions(values);
        verifyNoMoreInteractions(redis);
    }
}
