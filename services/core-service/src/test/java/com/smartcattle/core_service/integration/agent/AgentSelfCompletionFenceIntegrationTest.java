package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.integration.ai.gateway.AiInvocationContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** An observed PostgreSQL lock wait, not timing sleeps, separates dispatch from stale result acceptance. */
@SpringBootTest(properties = {"app.subscription.entitlements.mode=ENFORCE", "APP_AGENT_ACTIONS_ENABLED=true",
        "app.mcp.enabled=false", "app.ai.credentials.enabled=true", "app.ai.gateway.enabled=true"})
class AgentSelfCompletionFenceIntegrationTest extends DelegatedProposalTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static Path keyFile;
    @DynamicPropertySource static void configuration(DynamicPropertyRegistry registry) throws Exception {
        SCHEMA.bind(registry); keyFile = Files.createTempFile("self-completion-fixture-", ".key");
        Files.writeString(keyFile, Base64.getEncoder().encodeToString(new byte[32]));
        registry.add("app.ai.credentials.active-key-id", () -> "fixture");
        registry.add("app.ai.credentials.key-files.fixture", keyFile::toString);
        for (String capability : new String[]{"INTENT", "ACTION_DRAFT", "ADVICE"}) {
            String prefix = "app.ai.gateway.routes." + capability + "[0].";
            registry.add(prefix + "provider", () -> "OPENAI"); registry.add(prefix + "model", () -> "fixture-no-network");
            registry.add(prefix + "timeout", () -> "PT2S"); registry.add(prefix + "max-concurrent-calls", () -> "4");
        }
    }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) throws Exception {
        SCHEMA.drop(jdbc); if (keyFile != null) Files.deleteIfExists(keyFile);
    }
    @Autowired ObjectMapper providerJson;

    @ParameterizedTest
    @CsvSource({"messages,POLICY,409", "messages,KEY,409", "messages,TOKEN,403",
            "action-drafts,POLICY,409", "action-drafts,KEY,409", "action-drafts,TOKEN,403"})
    void authorityChangedWhileCompletionWaitsCannotCommitHistoryProposalOrQuota(String route, String change, int expected) throws Exception {
        call(as(put("/farms/{farm}/ai-provider-keys/OPENAI", actor.farm()).secure(true), actor),
                Map.of("key", "fake-private-fixture", "expectedRevision", 0), 200);
        call(as(put("/farms/{farm}/ai-settings", actor.farm()).secure(true), actor),
                Map.of("mode", "BYOK", "expectedRevision", 1, "platformFallbackConsent", false), 200);
        var target = cattle(); var at = LocalDateTime.now().minusHours(1).withSecond(0).withNano(0);
        String prompt = "Ghi nhận chăm sóc bò " + target + " lúc " + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                + " nội dung kiểm tra móng, kết quả bình thường";
        var choice = new AgentActionDraftChoice.ProposeTyped("care_record.create", providerJson.readTree(json.writeValueAsString(Map.of(
                "cattleId", target, "performedAt", at, "content", "kiểm tra móng", "result", "bình thường"))));
        var entered = new CountDownLatch(1); var returnProvider = new CountDownLatch(1); var calls = new AtomicInteger();
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            calls.incrementAndGet(); entered.countDown(); assertThat(returnProvider.await(10, TimeUnit.SECONDS)).isTrue(); return choice;
        }).when(drafts).plan(any(AiInvocationContext.class), anyString());
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            calls.incrementAndGet(); entered.countDown(); assertThat(returnProvider.await(10, TimeUnit.SECONDS)).isTrue();
            return new AgentIntent(ReplyKind.CLARIFICATION, "none", null, null, null, null, null, "OBJECT");
        }).when(planner).plan(any(AiInvocationContext.class), anyString(), anyList());
        try (Connection blocker = jdbc.getDataSource().getConnection(); var executor = Executors.newSingleThreadExecutor()) {
            blocker.setAutoCommit(false);
            try {
                var attempt = executor.submit(() -> submit(route, key(), prompt, expected));
                assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
                int blockerPid;
                try (var statement = blocker.createStatement(); var row = statement.executeQuery("SELECT pg_backend_pid()")) {
                    assertThat(row.next()).isTrue(); blockerPid = row.getInt(1);
                }
                try (var statement = blocker.prepareStatement("SELECT id FROM farms WHERE id=? FOR UPDATE")) {
                    statement.setObject(1, actor.farm()); try (var row = statement.executeQuery()) { assertThat(row.next()).isTrue(); }
                }
                String sql = change.equals("TOKEN") ? "UPDATE users SET token_version=token_version+1 WHERE id=?"
                        : change.equals("KEY") ? "UPDATE farm_ai_provider_keys SET status='REVOKED',revision=revision+1,encrypted_key=NULL,wrapping_key_id=NULL WHERE farm_id=?"
                        : "UPDATE farm_ai_policies SET revision=revision+1 WHERE farm_id=?";
                try (var statement = blocker.prepareStatement(sql)) {
                    statement.setObject(1, change.equals("TOKEN") ? actor.user() : actor.farm()); assertThat(statement.executeUpdate()).isEqualTo(1);
                }
                if (change.equals("KEY")) try (var statement = blocker.prepareStatement("UPDATE farm_ai_policies SET revision=revision+1 WHERE farm_id=?")) {
                    statement.setObject(1, actor.farm()); assertThat(statement.executeUpdate()).isEqualTo(1);
                }
                returnProvider.countDown(); boolean waiting = false; long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
                while (System.nanoTime() < deadline) {
                    waiting = Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid)))", Boolean.class, blockerPid));
                    if (waiting) break; Thread.sleep(20);
                }
                assertThat(waiting).as("result completion actually waited behind the uncommitted authority change").isTrue();
                blocker.commit(); attempt.get(15, TimeUnit.SECONDS);
            } finally { returnProvider.countDown(); blocker.rollback(); }
        }
        assertThat(calls).hasValue(1); assertThat(counter("used")).isZero(); assertThat(counter("reserved")).isZero();
        assertThat(messages()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE conversation_id=?", Integer.class, conversation)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_records WHERE farm_id=?", Integer.class, actor.farm())).isZero();
    }
}
