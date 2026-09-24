package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class PasswordLoginThrottle {

    static final int MAX_FAILURES = 5;
    static final Duration WINDOW = Duration.ofMinutes(15);
    private static final String KEY_PREFIX = "auth:password-failures:";

    private final StringRedisTemplate redis;

    public void checkAllowed(String identifier) {
        checkAllowedKey(keyForIdentifier(identifier));
    }

    public void checkAllowedForAccount(UUID userId) {
        checkAllowedKey(keyForAccount(userId));
    }

    private void checkAllowedKey(String key) {
        try {
            String rawCount = redis.opsForValue().get(key);
            if (rawCount != null && parseCount(rawCount) >= MAX_FAILURES) {
                throw new AppException(ErrorCode.TOO_MANY_REQUESTS);
            }
        } catch (DataAccessException exception) {
            throw unavailable();
        }
    }

    public void recordFailure(String identifier) {
        recordFailureKey(keyForIdentifier(identifier));
    }

    public void recordFailureForAccount(UUID userId) {
        recordFailureKey(keyForAccount(userId));
    }

    private void recordFailureKey(String key) {
        try {
            Long count = redis.opsForValue().increment(key);
            if (count == null) {
                throw unavailable();
            }
            if (count == 1L) {
                redis.expire(key, WINDOW);
            }
        } catch (DataAccessException exception) {
            throw unavailable();
        }
    }

    public void clear(String identifier) {
        clearKey(keyForIdentifier(identifier));
    }

    public void clearForAccount(UUID userId) {
        clearKey(keyForAccount(userId));
    }

    private void clearKey(String key) {
        try {
            redis.delete(key);
        } catch (DataAccessException exception) {
            throw unavailable();
        }
    }

    private String keyForIdentifier(String identifier) {
        String normalized = identifier == null ? "" : identifier.trim().toLowerCase(Locale.ROOT);
        return keyFor("identifier:" + normalized);
    }

    private String keyForAccount(UUID userId) {
        return keyFor("account:" + userId);
    }

    private String keyFor(String value) {
        byte[] digest;
        try {
            digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
        return KEY_PREFIX + HexFormat.of().formatHex(digest);
    }

    private long parseCount(String rawCount) {
        try {
            return Long.parseLong(rawCount);
        } catch (NumberFormatException exception) {
            throw unavailable();
        }
    }

    private AppException unavailable() {
        return new AppException(ErrorCode.SERVICE_UNAVAILABLE);
    }
}
