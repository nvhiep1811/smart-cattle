package com.smartcattle.core_service.domain.auth.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class PasswordResetTokenKeyTest {
    // Independently known SHA-256 test vector; never a real reset capability.
    private static final String KEY = "auth:reset_token:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    @Test void tokenIsHashedConsistentlyForStorageLookupAndAtomicConsumption() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        UUID userId = UUID.randomUUID();
        var service = new PasswordResetRedisService(redis, new ObjectMapper());
        var capability = PasswordResetRedisService.ResetToken.forCredential(userId, "encoded-test-password");
        String stored = userId + ":" + capability.credentialFingerprint();
        when(values.get(KEY)).thenReturn(stored);
        when(values.getAndDelete(KEY)).thenReturn(stored, (String) null);

        service.saveResetToken("abc", userId, "encoded-test-password", 15);
        verify(values).set(KEY, stored, Duration.ofMinutes(15));
        assertThat(service.getUserIdByResetToken("abc")).contains(userId);
        assertThat(service.consumeResetToken("abc")).contains(capability);
        assertThat(service.consumeResetToken("abc")).isEmpty();
        verify(values, never()).set(eq("auth:reset_token:abc"), anyString(), any(Duration.class));
        verify(values, never()).get("auth:reset_token:abc");
        verify(values, never()).getAndDelete("auth:reset_token:abc");
    }
}
