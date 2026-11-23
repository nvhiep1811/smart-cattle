package com.smartcattle.core_service.integration.approval;

import com.smartcattle.core_service.common.aspect.TrustedClientIpResolver;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.config.properties.RateLimitProperties;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Opt-in real Lua checks; use the same dedicated Redis endpoint as the password-throttle suite. */
@EnabledIfSystemProperty(named = "auth.throttle.redis.enabled", matches = "true")
class HumanApprovalRateLimiterRedisTest {
    private static LettuceConnectionFactory connections;
    private static StringRedisTemplate redis;
    private static HumanApprovalRateLimiter limiter;
    private final List<String> owned = new ArrayList<>();
    private static final String PREFIX = "human:approval:{human-approval}:";

    @BeforeAll static void connect() {
        var configuration = new RedisStandaloneConfiguration("localhost", 16379);
        configuration.setDatabase(15);
        String password = System.getenv("SPRING_DATA_REDIS_PASSWORD");
        if (password != null && !password.isBlank()) configuration.setPassword(password);
        var client = LettuceClientConfiguration.builder().commandTimeout(Duration.ofSeconds(3))
                .shutdownTimeout(Duration.ofMillis(100)).build();
        connections = new LettuceConnectionFactory(configuration, client);
        connections.afterPropertiesSet(); connections.start();
        redis = new StringRedisTemplate(connections);
        limiter = new HumanApprovalRateLimiter(redis, new TrustedClientIpResolver(new RateLimitProperties("")));
    }

    @AfterEach void removeOwnedKeys() { if (!owned.isEmpty()) redis.delete(owned); }
    @AfterAll static void disconnect() { if (connections != null) connections.destroy(); }

    @Test void loginSingleKeyWindowAdmitsFiveThenRejectsAndExpires() {
        var request = request();
        String key = own(PREFIX + "LOGIN:ip:" + request.getRemoteAddr());
        for (int i = 0; i < 5; i++) limiter.checkLogin(request);
        denied(() -> limiter.checkLogin(request));
        assertThat(redis.opsForZSet().zCard(key)).isEqualTo(5L);
        assertThat(redis.getExpire(key)).isBetween(1L, 60L);
    }

    @Test void decisionWindowRejectsByEitherIdentityWithoutChargingTheOtherBucket() {
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        var request = request();
        String actor = own(PREFIX + "DECISION:actor:" + first);
        String ip = own(PREFIX + "DECISION:ip:" + request.getRemoteAddr());
        String otherActor = own(PREFIX + "DECISION:actor:" + second);
        for (int i = 0; i < 20; i++) limiter.check(first, request, HumanApprovalRateLimiter.Operation.DECISION);
        denied(() -> limiter.check(second, request, HumanApprovalRateLimiter.Operation.DECISION));
        assertThat(redis.hasKey(otherActor)).isFalse();
        var otherIp = request();
        String freshIp = own(PREFIX + "DECISION:ip:" + otherIp.getRemoteAddr());
        denied(() -> limiter.check(first, otherIp, HumanApprovalRateLimiter.Operation.DECISION));
        assertThat(redis.hasKey(freshIp)).isFalse();
        assertThat(redis.opsForZSet().zCard(actor)).isEqualTo(20L);
        assertThat(redis.opsForZSet().zCard(ip)).isEqualTo(20L);
    }

    private MockHttpServletRequest request() {
        var request = new MockHttpServletRequest();
        int suffix = UUID.randomUUID().hashCode() & 0xffff;
        request.setRemoteAddr("198.18." + (suffix >>> 8) + "." + (suffix & 255));
        return request;
    }
    private String own(String key) { owned.add(key); return key; }
    private void denied(Runnable operation) {
        assertThatThrownBy(operation::run).isInstanceOfSatisfying(AppException.class,
                failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.TOO_MANY_REQUESTS));
    }
}
