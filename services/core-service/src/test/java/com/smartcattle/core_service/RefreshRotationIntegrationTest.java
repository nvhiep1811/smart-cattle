package com.smartcattle.core_service;

import com.smartcattle.core_service.common.exception.*;
import com.smartcattle.core_service.domain.auth.dto.RefreshTokenRequest;
import com.smartcattle.core_service.domain.auth.service.AuthService;
import com.smartcattle.core_service.domain.farm.dto.OnboardingRequest;
import com.smartcattle.core_service.domain.farm.service.OnboardingService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class RefreshRotationIntegrationTest {
    @Autowired OnboardingService onboarding;
    @Autowired AuthService auth;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    @Test void simultaneousRefreshRequestsCannotBothRotateOneToken() throws Exception {
        String name = "race_" + UUID.randomUUID().toString().replace("-", "");
        var session = onboarding.register(new OnboardingRequest(name, name + "@example.test", "StrongPass!123", name, "Race farm", null));
        UUID userId = session.getUser().getId();
        UUID farmId = session.getUser().getMemberships().getFirst().farmId();
        try (var executor = Executors.newFixedThreadPool(2)) {
            var ready = new CountDownLatch(2); var start = new CountDownLatch(1);
            Callable<Boolean> refresh = () -> {
                ready.countDown(); start.await();
                var request = new RefreshTokenRequest(); request.setRefreshToken(session.getRefreshToken());
                try { auth.refreshToken(request); return true; }
                catch (AppException ex) { assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.REFRESH_TOKEN_INVALID); return false; }
            };
            var a = executor.submit(refresh); var b = executor.submit(refresh);
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue(); start.countDown();
            assertThat(List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
            assertThat(jdbc.queryForObject("select count(*) from refresh_tokens where user_id=? and revoked=false", Integer.class, userId))
                    .isEqualTo(1);
        } finally {
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                jdbc.update("delete from refresh_tokens where user_id=?", userId);
                jdbc.update("delete from farm_subscriptions where farm_id=?", farmId);
                jdbc.update("delete from farm_memberships where farm_id=?", farmId);
                jdbc.update("delete from farms where id=?", farmId);
                jdbc.update("delete from users where id=?", userId);
            });
        }
    }
}
