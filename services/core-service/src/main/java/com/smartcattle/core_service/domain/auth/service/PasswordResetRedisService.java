package com.smartcattle.core_service.domain.auth.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class PasswordResetRedisService {

    private static final String RESET_TOKEN_KEY_PREFIX = "auth:reset_token:";
    private final StringRedisTemplate stringRedisTemplate;

    /**
     * Stores a password reset token in Redis with automatic TTL expiration (e.g. 15 minutes)
     */
    public void saveResetToken(String resetToken, UUID userId, long ttlMinutes) {
        String key = RESET_TOKEN_KEY_PREFIX + resetToken;
        stringRedisTemplate.opsForValue().set(key, userId.toString(), ttlMinutes, TimeUnit.MINUTES);
        log.info("Stored password reset token in Redis for user ID {}, expires in {}m", userId, ttlMinutes);
    }

    /**
     * Retrieves the userId associated with a reset token if valid and not expired
     */
    public Optional<UUID> getUserIdByResetToken(String resetToken) {
        String key = RESET_TOKEN_KEY_PREFIX + resetToken;
        String userIdStr = stringRedisTemplate.opsForValue().get(key);
        if (userIdStr == null || userIdStr.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(userIdStr));
        } catch (IllegalArgumentException e) {
            log.error("Invalid UUID stored in Redis for token {}: {}", resetToken, userIdStr);
            return Optional.empty();
        }
    }

    /**
     * Consumes and deletes a reset token from Redis to ensure single-use security
     */
    public Optional<UUID> consumeResetToken(String resetToken) {
        String key = RESET_TOKEN_KEY_PREFIX + resetToken;
        Optional<UUID> userIdOpt = getUserIdByResetToken(resetToken);
        if (userIdOpt.isPresent()) {
            stringRedisTemplate.delete(key);
            log.info("Consumed and removed reset token from Redis");
        }
        return userIdOpt;
    }
}
