package com.smartcattle.core_service.integration.foundation;

import com.smartcattle.core_service.domain.auth.service.PasswordResetRedisService;
import com.smartcattle.core_service.domain.auth.service.PasswordResetRedisService.ResetToken;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class RedisFoundationIntegrationTest {
    @Autowired PasswordResetRedisService tokens;
    @Autowired StringRedisTemplate redis;

    @Test void resetTokenHasTtlAndCanBeConsumedOnlyOnceUnderConcurrency() throws Exception {
        String token = "phase1b-test-" + UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        tokens.saveResetToken(token, userId, "test-credential", 15);
        assertThat(redis.getExpire("auth:reset_token:" + token)).isBetween(1L, 900L);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var ready = new CountDownLatch(2);
            var start = new CountDownLatch(1);
            Callable<Optional<ResetToken>> consume = () -> { ready.countDown(); start.await(); return tokens.consumeResetToken(token); };
            var a = executor.submit(consume); var b = executor.submit(consume);
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue(); start.countDown();
            var results = List.of(a.get(5, TimeUnit.SECONDS), b.get(5, TimeUnit.SECONDS));
            assertThat(results.stream().filter(opt -> opt.isPresent()).count()).isEqualTo(1);
            assertThat(results.stream().flatMap(result -> result.stream()).map(reset -> reset.userId()).toList()).containsExactly(userId);
            assertThat(redis.hasKey("auth:reset_token:" + token)).isFalse();
        } finally { redis.delete("auth:reset_token:" + token); }
    }
}
