package com.smartcattle.core_service.domain.auth.service;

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

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PasswordLoginThrottleTest {

    @Mock StringRedisTemplate redis;
    @Mock ValueOperations<String, String> values;

    private PasswordLoginThrottle throttle;

    @BeforeEach
    void setUp() {
        when(redis.opsForValue()).thenReturn(values);
        throttle = new PasswordLoginThrottle(redis);
    }

    @Test
    void normalizesAndHashesIdentifierWithoutPuttingRawAccountDataInRedisKey() {
        when(values.get(anyString())).thenReturn(null);

        throttle.checkAllowed("  Farmer@Example.com ");

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(values).get(key.capture());
        assertThat(key.getValue()).startsWith("auth:password-failures:");
        assertThat(key.getValue()).doesNotContain("Farmer", "Example.com", "@");
    }

    @Test
    void blocksAtFailureThresholdAndClearsTheSameIdentifierBucket() {
        when(values.get(anyString())).thenReturn("5");

        assertThatThrownBy(() -> throttle.checkAllowed("user@example.com"))
                .isInstanceOfSatisfying(AppException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TOO_MANY_REQUESTS));

        throttle.clear(" USER@example.com ");

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(redis).delete(key.capture());
        assertThat(key.getValue()).startsWith("auth:password-failures:");
        assertThat(key.getValue()).doesNotContain("USER", "example.com", "@");
    }

    @Test
    void recordsFailureWithAWindowedRedisCounter() {
        when(values.increment(anyString())).thenReturn(1L);

        throttle.recordFailure("user@example.com");

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(values).increment(key.capture());
        verify(redis).expire(eq(key.getValue()), eq(Duration.ofMinutes(15)));
    }

    @Test
    void failsClosedWhenRedisIsUnavailable() {
        when(values.get(anyString())).thenThrow(new RedisConnectionFailureException("Redis is down"));

        assertThatThrownBy(() -> throttle.checkAllowed("user@example.com"))
                .isInstanceOfSatisfying(AppException.class, exception ->
                        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }
}
