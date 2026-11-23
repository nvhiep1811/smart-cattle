package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.repository.OwnerFreeAllocationRepository;
import com.smartcattle.core_service.domain.subscription.service.OwnerFreeEligibilityService;
import com.smartcattle.core_service.testsupport.ai.AiUsageTestDatabase;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

class FreeAllocationConcurrencyIntegrationTest extends AiUsageTestDatabase {
    @Test void onlyOneOfTwoConcurrentFarmClaimsReceivesFree() throws Exception {
        jdbc.update("""
                UPDATE onboarding_policy_cutovers SET phase='ACTIVE',cutoff_at=CURRENT_TIMESTAMP,
                    manifest_sha256=?,captured_farm_count=0,activated_at=CURRENT_TIMESTAMP WHERE singleton
                """, "c".repeat(64));
        UUID secondFarm = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Other concurrent farm')", secondFarm);
        addMember(secondFarm, owner, "FARM_OWNER");
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> attempt(farm, ready, start));
            var second = pool.submit(() -> attempt(secondFarm, ready, start));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            int claimed = first.get(15, TimeUnit.SECONDS) + second.get(15, TimeUnit.SECONDS);
            assertThat(claimed).isEqualTo(1);
        } finally {
            start.countDown();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM owner_free_allocations WHERE owner_user_id=?", Integer.class, owner))
                .isEqualTo(1);
    }

    private int attempt(UUID targetFarm, CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Concurrency fixture did not start");
        var transaction = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
        transaction.setTimeout((int) Duration.ofSeconds(10).toSeconds());
        try {
            transaction.executeWithoutResult(status ->
                    new OwnerFreeEligibilityService(new OwnerFreeAllocationRepository(jdbc)).claim(owner, targetFarm));
            return 1;
        } catch (AppException conflict) {
            assertThat(conflict.getErrorCode()).isEqualTo(ErrorCode.FREE_ALLOCATION_UNAVAILABLE);
            return 0;
        }
    }
}
