package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.common.aspect.TrustedClientIpResolver;
import com.smartcattle.core_service.config.properties.RateLimitProperties;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.User;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

/** No application context or database; only random, owned keys on dedicated local test Redis. */
@EnabledIfSystemProperty(named = "auth.throttle.redis.enabled", matches = "true")
class PasswordLoginThrottleRedisRegressionTest {
    private static LettuceConnectionFactory connections;
    private static StringRedisTemplate redis;
    private static PasswordLoginThrottle throttle;
    private final List<String> ownedKeys = new ArrayList<>();

    @BeforeAll
    static void connectOnlyToDedicatedTestRedis() {
        RedisStandaloneConfiguration configuration = new RedisStandaloneConfiguration("localhost", 16379);
        configuration.setDatabase(15);
        String password = System.getenv("SPRING_DATA_REDIS_PASSWORD");
        if (password != null && !password.isBlank()) {
            configuration.setPassword(password);
        }
        LettuceClientConfiguration client = LettuceClientConfiguration.builder()
                .commandTimeout(Duration.ofSeconds(3))
                .shutdownTimeout(Duration.ofMillis(100))
                .build();
        connections = new LettuceConnectionFactory(configuration, client);
        connections.afterPropertiesSet();
        connections.start();
        redis = new StringRedisTemplate(connections);
        throttle = new PasswordLoginThrottle(redis, new TrustedClientIpResolver(new RateLimitProperties("")));
    }

    @AfterEach
    void deleteOnlyOwnedFixtureKeys() {
        if (redis != null && !ownedKeys.isEmpty()) {
            redis.delete(ownedKeys);
        }
    }

    @AfterAll
    static void closeOwnedConnections() {
        if (connections != null) {
            connections.destroy();
        }
    }

    @Test
    void tokenVersionChangeStartsAFreshLoginBudgetWithoutClearingThePreviousOne() {
        User user = User.builder().id(UUID.randomUUID()).tokenVersion(1L).build();
        String identifier = newIdentifier();
        var previous = throttle.loginBudget(identifier, user);
        ownedKeys.add(previous.source());
        ownedKeys.add(previous.aggregate());
        for (int i = 0; i < 5; i++) throttle.failedLogin(previous);
        assertBlocked(() -> throttle.checkLogin(previous));

        user.setTokenVersion(2L);
        var current = throttle.loginBudget(identifier, user);
        assertThat(current.source()).isNotEqualTo(previous.source());
        assertThat(current.aggregate()).isNotEqualTo(previous.aggregate());
        throttle.checkLogin(current);
        assertBlocked(() -> throttle.checkLogin(previous));
    }

    @Test
    void firstFailureCreatesCounterWithFifteenMinuteExpiry() {
        String identifier = newIdentifier();
        String key = identifierKey(identifier);

        throttle.recordFailure(identifier);

        assertThat(redis.opsForValue().get(key)).isEqualTo("1");
        assertFifteenMinuteExpiry(key);
    }

    @Test
    void clientSideExpiryInterruptionCannotLeavePersistentCounter() {
        String identifier = newIdentifier();
        String key = identifierKey(identifier);
        StringRedisTemplate interrupted = spy(redis);
        doThrow(new RedisConnectionFailureException("Client interrupted before separate expiry"))
                .when(interrupted).expire(anyString(), any(Duration.class));

        // Real Redis execution remains intact; only the unsafe separate client command is interrupted.
        assertThatCode(() -> new PasswordLoginThrottle(interrupted, new TrustedClientIpResolver(new RateLimitProperties(""))).recordFailure(identifier))
                .doesNotThrowAnyException();

        assertThat(redis.opsForValue().get(key)).isEqualTo("1");
        assertFifteenMinuteExpiry(key);
    }

    @Test
    void subsequentFailureRepairsPersistentCounterWithoutResettingCount() {
        String identifier = newIdentifier();
        String key = identifierKey(identifier);
        redis.opsForValue().set(key, "3");
        assertThat(redis.getExpire(key, TimeUnit.MILLISECONDS)).isEqualTo(-1L);

        throttle.recordFailure(identifier);

        assertThat(redis.opsForValue().get(key)).isEqualTo("4");
        assertFifteenMinuteExpiry(key);
    }

    @Test
    void checkingAlreadyBlockedPersistentIdentifierRepairsExpiryButStillBlocks() {
        String identifier = newIdentifier();
        String key = identifierKey(identifier);
        redis.opsForValue().set(key, "5");

        assertBlocked(() -> throttle.checkAllowed(identifier));

        assertThat(redis.opsForValue().get(key)).isEqualTo("5");
        assertFifteenMinuteExpiry(key);
    }

    @Test
    void checkingAlreadyBlockedPersistentAccountRepairsExpiryButStillBlocks() {
        UUID userId = UUID.randomUUID();
        String key = ownKey("account:" + userId);
        redis.opsForValue().set(key, "8");

        assertBlocked(() -> throttle.checkAllowedForAccount(userId));

        assertThat(redis.opsForValue().get(key)).isEqualTo("8");
        assertFifteenMinuteExpiry(key);
    }

    @Test
    void furtherFailuresAndChecksDoNotRestartExistingWindow() {
        String identifier = newIdentifier();
        String key = identifierKey(identifier);
        redis.opsForValue().set(key, "4", Duration.ofMinutes(3));
        Long remaining = redis.getExpire(key, TimeUnit.MILLISECONDS);

        throttle.recordFailure(identifier);
        assertBlocked(() -> throttle.checkAllowed(identifier));

        assertThat(redis.opsForValue().get(key)).isEqualTo("5");
        assertThat(redis.getExpire(key, TimeUnit.MILLISECONDS)).isBetween(1L, remaining);
    }

    @Test
    void fifthFailureBlocksAndSuccessfulClearAllowsSameNormalizedIdentifier() {
        String identifier = newIdentifier();
        String key = identifierKey(identifier);
        for (int i = 0; i < 4; i++) {
            throttle.recordFailure(identifier);
        }
        assertThatCode(() -> throttle.checkAllowed(identifier)).doesNotThrowAnyException();
        throttle.recordFailure(identifier);
        assertBlocked(() -> throttle.checkAllowed(identifier));

        throttle.clear("  " + identifier.toUpperCase() + "  ");

        assertThat(redis.hasKey(key)).isFalse();
        assertThatCode(() -> throttle.checkAllowed(identifier)).doesNotThrowAnyException();
        assertThat(redis.hasKey(key)).isFalse();
    }

    @Test
    void concurrentFailuresKeepEveryIncrementAndFifteenMinuteExpiry() throws Exception {
        String identifier = newIdentifier();
        String key = identifierKey(identifier);
        CountDownLatch ready = new CountDownLatch(8);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(8)) {
            List<Future<?>> tasks = new ArrayList<>();
            for (int worker = 0; worker < 8; worker++) {
                tasks.add(executor.submit(() -> {
                    ready.countDown();
                    if (!start.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Concurrent fixture did not start");
                    }
                    for (int attempt = 0; attempt < 4; attempt++) {
                        throttle.recordFailure(identifier);
                    }
                    return null;
                }));
            }
            try {
                assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            } finally {
                start.countDown();
            }
            for (Future<?> task : tasks) {
                task.get(10, TimeUnit.SECONDS);
            }
        }

        assertThat(redis.opsForValue().get(key)).isEqualTo("32");
        assertFifteenMinuteExpiry(key);
        assertBlocked(() -> throttle.checkAllowed(identifier));
    }

    @Test
    void recoveredLockActuallyExpiresAndDoesNotRecreateMissingCounter() throws Exception {
        String identifier = newIdentifier();
        String key = identifierKey(identifier);
        redis.opsForValue().set(key, "5");
        assertBlocked(() -> throttle.checkAllowed(identifier));
        assertFifteenMinuteExpiry(key);

        // Shorten only this owned fixture after verifying the real repair uses the full 15-minute window.
        assertThat(redis.expire(key, Duration.ofMillis(20))).isTrue();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (Boolean.TRUE.equals(redis.hasKey(key)) && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }

        assertThat(redis.hasKey(key)).isFalse();
        assertThatCode(() -> throttle.checkAllowed(identifier)).doesNotThrowAnyException();
        assertThat(redis.hasKey(key)).isFalse();
    }

    @Test
    void malformedCounterFailsClosedForBothCheckAndFailureRecording() {
        String identifier = newIdentifier();
        String key = identifierKey(identifier);
        redis.opsForValue().set(key, "not-a-count");

        assertUnavailable(() -> throttle.checkAllowed(identifier));
        assertUnavailable(() -> throttle.recordFailure(identifier));

        assertThat(redis.opsForValue().get(key)).isEqualTo("not-a-count");
    }

    private String newIdentifier() {
        return "throttle-regression-" + UUID.randomUUID() + "@example.invalid";
    }

    private String identifierKey(String identifier) {
        return ownKey("identifier:" + identifier);
    }

    private String ownKey(String value) {
        try {
            String key = "auth:password-failures:" + HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
            ownedKeys.add(key);
            return key;
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static void assertFifteenMinuteExpiry(String key) {
        assertThat(redis.getExpire(key, TimeUnit.MILLISECONDS)).isBetween(895_000L, 900_000L);
    }

    private static void assertBlocked(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(AppException.class, exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TOO_MANY_REQUESTS));
    }

    private static void assertUnavailable(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(AppException.class, exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }
}
