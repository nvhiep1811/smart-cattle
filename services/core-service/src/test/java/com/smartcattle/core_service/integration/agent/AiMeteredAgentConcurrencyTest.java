package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiMeteredAgentConcurrencyTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Test void sameKeyConcurrentRequestsHaveOnePlannerAndOneExchange() throws Exception {
        String key = key();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(planner.plan(anyString(), anyList())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            entered.countDown();
            assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            return advice();
        });
        try (var executor = Executors.newSingleThreadExecutor()) {
            var first = executor.submit(() -> message(key, "Chăm sóc", 201).path("data"));
            try {
                assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(message(key, "Chăm sóc", 409).path("code").asString()).isEqualTo("AI_REQUEST_IN_PROGRESS");
                message(key, "Yêu cầu khác", 409);
                assertThat(counter("reserved")).isEqualTo(1);
            } finally { release.countDown(); }
            var result = first.get(10, TimeUnit.SECONDS);
            assertThat(message(key, "Chăm sóc", 201).path("data")).isEqualTo(result);
        }
        assertThat(counter("used")).isEqualTo(1);
        assertThat(counter("reserved")).isZero();
        assertThat(messages()).isEqualTo(2);
        verify(planner, times(1)).plan(anyString(), anyList());
    }

    @Test void concurrentDraftRetryDoesNotInvokeThePlannerTwice() throws Exception {
        String key = key();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(drafts.plan(anyString())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            entered.countDown();
            assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            return new AgentActionDraftChoice.NoAction(AgentActionDraftChoice.Reason.UNSUPPORTED, null);
        });
        try (var executor = Executors.newSingleThreadExecutor()) {
            var first = executor.submit(() -> draft(key, "Chăm sóc", 201).path("data"));
            try {
                assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(draft(key, "Chăm sóc", 409).path("code").asString()).isEqualTo("AI_REQUEST_IN_PROGRESS");
                assertThat(counter("reserved")).isEqualTo(1);
            } finally { release.countDown(); }
            var result = first.get(10, TimeUnit.SECONDS);
            assertThat(draft(key, "Chăm sóc", 201).path("data")).isEqualTo(result);
        }
        assertThat(counter("used")).isEqualTo(1);
        assertThat(counter("reserved")).isZero();
        assertThat(messages()).isEqualTo(2);
        verify(drafts, times(1)).plan(anyString());
    }
}
