package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.aspect.TrustedClientIpResolver;
import com.smartcattle.core_service.domain.auth.entity.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class PasswordLoginThrottle {

    static final int MAX_FAILURES = 5;
    static final Duration WINDOW = Duration.ofMinutes(15);
    private static final String KEY_PREFIX = "auth:password-failures:";
    private static final DefaultRedisScript<Long> RECORD_FAILURE = new DefaultRedisScript<>("""
            local count = redis.call('INCR', KEYS[1])
            if redis.call('PTTL', KEYS[1]) == -1 then
                redis.call('PEXPIRE', KEYS[1], ARGV[1])
            end
            return count
            """, Long.class);
    private static final DefaultRedisScript<String> CHECK_FAILURES = new DefaultRedisScript<>("""
            local count = redis.call('GET', KEYS[1])
            if not count then return '0' end
            if redis.call('PTTL', KEYS[1]) == -1 then
                redis.call('PEXPIRE', KEYS[1], ARGV[1])
            end
            return count
            """, String.class);

    private final StringRedisTemplate redis;
    private final TrustedClientIpResolver clientIps;

    @Autowired
    public PasswordLoginThrottle(StringRedisTemplate redis, TrustedClientIpResolver clientIps) {
        this.redis = redis;
        this.clientIps = clientIps;
    }

    // Password reset changes tokenVersion, retiring both login budgets without enumerating addresses.
    record LoginBudget(String aggregate, String source) { }

    LoginBudget loginBudget(String identifier, User user) {
        String target = user == null ? "unknown:" + identifier.toLowerCase(Locale.ROOT)
                : "user:" + user.getId() + ":" + user.getTokenVersion();
        String source = RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? clientIps.resolve(attributes.getRequest()) : "local";
        return new LoginBudget(keyFor("login:" + target), keyFor("login-source:" + target + ":" + source));
    }

    void checkLogin(LoginBudget budget) {
        long local = failures(budget.source());
        // Under distributed pressure restrict repeat failures, never a clean source's first attempt.
        if (local >= MAX_FAILURES || (local > 0 && failures(budget.aggregate()) >= MAX_FAILURES)) {
            throw new AppException(ErrorCode.TOO_MANY_REQUESTS);
        }
    }

    void failedLogin(LoginBudget budget) {
        recordFailureKey(budget.source());
        recordFailureKey(budget.aggregate());
    }

    void successfulLogin(LoginBudget budget) {
        clearKey(budget.source());
        clearKey(budget.aggregate());
    }

    public void checkAllowed(String identifier) {
        checkAllowedKey(keyForIdentifier(identifier));
    }

    public void checkAllowedForAccount(UUID userId) {
        checkAllowedKey(keyForAccount(userId));
    }

    private void checkAllowedKey(String key) {
        if (failures(key) >= MAX_FAILURES) throw new AppException(ErrorCode.TOO_MANY_REQUESTS);
    }

    private long failures(String key) {
        try {
            String rawCount = redis.execute(CHECK_FAILURES, List.of(key), Long.toString(WINDOW.toMillis()));
            if (rawCount == null) {
                throw unavailable();
            }
            return parseCount(rawCount);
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
            Long count = redis.execute(RECORD_FAILURE, List.of(key), Long.toString(WINDOW.toMillis()));
            if (count == null) {
                throw unavailable();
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
