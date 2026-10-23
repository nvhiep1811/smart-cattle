package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;
import com.smartcattle.core_service.domain.ai_settings.dto.FarmAiDtos.Mode;
import com.smartcattle.core_service.domain.ai_settings.repository.FarmAiRepository;
import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.Provider;
import com.smartcattle.core_service.integration.ai.gateway.AiInvocationContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** Actual encrypted farm-key/policy storage, fake provider port; never dispatches real provider traffic. */
@SpringBootTest(properties = {"app.subscription.entitlements.mode=ENFORCE", "APP_AGENT_ACTIONS_ENABLED=true", "app.mcp.enabled=false",
        "app.proposals.delegated.creation-enabled=true", "app.ai.credentials.enabled=true", "app.ai.gateway.enabled=true"})
class AgentDelegatedByokIntegrationTest extends DelegatedProposalTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static Path keyFile;
    @DynamicPropertySource static void configure(DynamicPropertyRegistry registry) throws Exception {
        SCHEMA.bind(registry); keyFile = Files.createTempFile("delegated-byok-fixture-", ".key");
        Files.writeString(keyFile, Base64.getEncoder().encodeToString(new byte[32]));
        registry.add("app.ai.credentials.active-key-id", () -> "fixture");
        registry.add("app.ai.credentials.key-files.fixture", keyFile::toString);
        for (String capability : new String[]{"INTENT", "ACTION_DRAFT", "ADVICE"}) {
            String prefix = "app.ai.gateway.routes." + capability + "[0].";
            registry.add(prefix + "provider", () -> "OPENAI"); registry.add(prefix + "model", () -> "fixture-model");
            registry.add(prefix + "timeout", () -> "PT2S"); registry.add(prefix + "max-concurrent-calls", () -> "4");
        }
    }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) throws Exception { SCHEMA.drop(jdbc); if (keyFile != null) Files.deleteIfExists(keyFile); }
    @Autowired ObjectMapper providerJson;
    @Autowired FarmAiRepository keys;
    @Autowired PlatformTransactionManager transactions;

    @Test void byokRevocationBetweenPlanningAndPersistDoesNotSwitchPayerOrWriteResult() throws Exception {
        var worker = worker(); var target = cattle();
        call(as(put("/farms/{farm}/ai-provider-keys/OPENAI", actor.farm()).secure(true), actor), Map.of("key", "private-fixture-key", "expectedRevision", 0), 200);
        call(as(put("/farms/{farm}/ai-settings", actor.farm()).secure(true), actor), Map.of("mode", "BYOK", "expectedRevision", 1, "platformFallbackConsent", false), 200);
        var at = LocalDateTime.now().minusHours(1).withSecond(0).withNano(0);
        String prompt = "Ghi nhận chăm sóc bò " + target + " lúc " + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                + " nội dung kiểm tra móng, kết quả bình thường";
        var candidate = new AgentActionDraftChoice.ProposeTyped("care_record.create", providerJson.readTree(json.writeValueAsString(Map.of(
                "cattleId", target, "performedAt", at, "content", "kiểm tra móng", "result", "bình thường"))));
        var calls = new AtomicInteger();
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse(); calls.incrementAndGet();
            AiInvocationContext context = invocation.getArgument(0);
            assertThat(context.mode()).isEqualTo(Mode.BYOK); assertThat(context.platformFallbackConsent()).isFalse();
            assertThat(context.credentialBindings()).containsKey(Provider.OPENAI);
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                keys.revoke(keys.key(actor.farm(), Provider.OPENAI).orElseThrow(), actor.user()); keys.touchPolicy(actor.farm(), actor.user());
            });
            return candidate;
        }).when(drafts).plan(any(AiInvocationContext.class), anyString());
        String key = key();
        for (int i = 0; i < 2; i++) call(as(post("/agent/conversations/{id}/delegated-action-drafts", worker.conversation()), worker.actor())
                .header("Idempotency-Key", key), Map.of("content", prompt), 409);
        assertThat(calls).hasValue(1); assertThat(counter("used")).isZero(); assertThat(counter("reserved")).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE conversation_id=?", Integer.class, worker.conversation())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?", Integer.class, worker.conversation())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_records WHERE farm_id=?", Integer.class, actor.farm())).isZero();
        assertThat(keys.policy(actor.farm()).mode()).isEqualTo(Mode.BYOK);
    }
}
