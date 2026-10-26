package com.smartcattle.core_service.integration.foundation;

import com.smartcattle.core_service.domain.auth.service.PasswordResetRedisService;
import com.smartcattle.core_service.domain.auth.service.PasswordResetRedisService.ResetToken;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class RedisFoundationIntegrationTest {
    @Autowired PasswordResetRedisService tokens;
    @Autowired StringRedisTemplate redis;

    @Test void resetTokenHasTtlAndCanBeConsumedOnlyOnceUnderConcurrency() throws Exception {
        String token = "phase1b-test-" + UUID.randomUUID();
        String key = resetKey(token);
        UUID userId = UUID.randomUUID();
        tokens.saveResetToken(token, userId, "test-credential", 15);
        assertThat(redis.getExpire(key)).isBetween(1L, 900L);
        assertThat(redis.hasKey("auth:reset_token:" + token)).isFalse();
        assertThat(tokens.getUserIdByResetToken(token)).contains(userId);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var ready = new CountDownLatch(2);
            var start = new CountDownLatch(1);
            Callable<Optional<ResetToken>> consume = () -> { ready.countDown(); start.await(); return tokens.consumeResetToken(token); };
            var a = executor.submit(consume); var b = executor.submit(consume);
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue(); start.countDown();
            var results = List.of(a.get(5, TimeUnit.SECONDS), b.get(5, TimeUnit.SECONDS));
            assertThat(results.stream().filter(opt -> opt.isPresent()).count()).isEqualTo(1);
            assertThat(results.stream().flatMap(Optional::stream).map(ResetToken::userId).toList()).containsExactly(userId);
            assertThat(redis.hasKey(key)).isFalse();
        } finally { redis.delete(key); }
    }

    @Test void rawLegacyKeyIsNotUsedEvenWhenItsValueIsOtherwiseValid() throws Exception {
        String token = "raw-legacy-test-" + UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        String key = "auth:reset_token:" + token;
        redis.opsForValue().set(key, userId + ":" + ResetToken.forCredential(userId, "test-credential").credentialFingerprint(),
                Duration.ofMinutes(1));
        try {
            assertThat(tokens.getUserIdByResetToken(token)).isEmpty();
            assertThat(tokens.consumeResetToken(token)).isEmpty();
            assertThat(redis.hasKey(key)).isTrue();
        } finally { redis.delete(key); }
    }

    private static String resetKey(String token) throws Exception {
        return "auth:reset_token:" + HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
    }
}
