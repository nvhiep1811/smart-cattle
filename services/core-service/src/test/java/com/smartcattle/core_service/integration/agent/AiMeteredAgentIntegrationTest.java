package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Actor;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import java.util.Map;
import java.util.UUID;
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
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class AiMeteredAgentIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Test void messageRetryReplaysAfterDowngrade() throws Exception {
        String key = key();
        var first = message(key, "Tư vấn chăm sóc", 201).path("data");
        policy(0, false);
        assertThat(message(key, "Tư vấn chăm sóc", 201).path("data")).isEqualTo(first);
        assertThat(counter("used")).isEqualTo(1);
        assertThat(counter("reserved")).isZero();
        assertThat(messages()).isEqualTo(2);
        assertThat(message(key(), "Tư vấn chăm sóc", 403).path("code").asString()).isEqualTo("FEATURE_NOT_INCLUDED");
        verify(planner, times(1)).plan(anyString(), anyList());
    }

    @Test void changedHistoryDoesNotInvalidateAdmittedRetry() throws Exception {
        String key = key();
        var first = message(key, "Yêu cầu đầu", 201).path("data");
        for (int i = 0; i < 12; i++) message(key(), "Yêu cầu sau " + i, 201);
        assertThat(message(key, "Yêu cầu đầu", 201).path("data")).isEqualTo(first);
        assertThat(counter("used")).isEqualTo(13);
        assertThat(messages()).isEqualTo(26);
        verify(planner, times(13)).plan(anyString(), anyList());
    }

    @Test void changedPayloadConflictsAndDeliberateNewKeyIsNewWork() throws Exception {
        String key = key();
        message(key, "Đầu tiên", 201);
        message(key, "Nội dung khác", 409);
        message(key(), "Nội dung khác", 201);
        assertThat(counter("used")).isEqualTo(2);
        assertThat(messages()).isEqualTo(4);
        verify(planner, times(2)).plan(anyString(), anyList());
    }

    @Test void missingMalformedKeyAndPrivateContentNeverReachAdmissionOrPlanner() throws Exception {
        message(null, "Tư vấn chăm sóc", 400);
        message("not-a-retry-key", "Tư vấn chăm sóc", 400);
        message(key(), "password=secret-password", 400);
        assertThat(messages()).isZero();
        assertThat(counter("reserved")).isZero();
        verifyNoInteractions(planner, drafts);
    }

    @Test void exhaustedSharedPoolDeniesNewWorkButStillReplays() throws Exception {
        policy(1, true);
        String key = key();
        var first = message(key, "Chăm sóc", 201).path("data");
        assertThat(message(key(), "Việc khác", 409).path("code").asString()).isEqualTo("AI_USAGE_LIMIT_EXCEEDED");
        assertThat(message(key, "Chăm sóc", 201).path("data")).isEqualTo(first);
        assertThat(counter("used")).isEqualTo(1);
        verify(planner, times(1)).plan(anyString(), anyList());
    }

    @Test void failedPlannerExchangeIsNotSuccessfulUsage() throws Exception {
        when(planner.plan(anyString(), anyList())).thenThrow(new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE, AiFailureEvidence.COMPLETE_NO_RESULT));
        String key = key();
        message(key, "Chăm sóc", 503);
        message(key, "Chăm sóc", 503);
        assertThat(counter("used")).isZero();
        assertThat(counter("reserved")).isZero();
        assertThat(messages()).isEqualTo(2);
        verify(planner, times(1)).plan(anyString(), anyList());
    }

    @Test void unknownProviderOutcomeRetainsReservationAndRetryDoesNotDispatchAgain() throws Exception {
        when(planner.plan(anyString(), anyList())).thenThrow(new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE, AiFailureEvidence.UNKNOWN));
        String key = key();
        message(key, "Chăm sóc", 503);
        assertThat(message(key, "Chăm sóc", 409).path("code").asString()).isEqualTo("AI_REQUEST_IN_PROGRESS");
        assertThat(counter("used")).isZero();
        assertThat(counter("reserved")).isEqualTo(1);
        assertThat(messages()).isEqualTo(2);
        verify(planner, times(1)).plan(anyString(), anyList());
    }

    @Test void revokedActorCannotCompleteOrReplay() throws Exception {
        when(planner.plan(anyString(), anyList())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?", actor.farm(), actor.user());
            return advice();
        });
        String key = key();
        message(key, "Chăm sóc", 403);
        message(key, "Chăm sóc", 403);
        assertThat(messages()).isZero();
        assertThat(counter("used")).isZero();
        assertThat(counter("reserved")).isZero();
        verify(planner, times(1)).plan(anyString(), anyList());
    }

    @Test void anotherFarmOrConversationIsRejectedBeforeAdmission() throws Exception {
        Actor other = owner();
        call(as(post("/agent/conversations/{id}/messages", conversation), other).header("Idempotency-Key", key()),
                Map.of("content", "Chăm sóc"), 404);
        assertThat(counter("reserved")).isZero();
        assertThat(messages()).isZero();
        verifyNoInteractions(planner, drafts);
    }

    @Test void ownerAndWorkerConsumeTheSameFarmPoolWithoutSharingPrivateConversations() throws Exception {
        policy(1, true);
        Actor account = owner();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), actor.farm(), account.user());
        Actor worker = new Actor(account.user(), actor.farm(), account.bearer());
        String workerConversation = call(as(post("/agent/conversations"), worker), null, 201).at("/data/id").asString();
        message(key(), "Chăm sóc", 201);
        var response = call(as(post("/agent/conversations/{id}/messages", workerConversation), worker)
                .header("Idempotency-Key", key()), Map.of("content", "Chăm sóc"), 409);
        assertThat(response.path("code").asString()).isEqualTo("AI_USAGE_LIMIT_EXCEEDED");
        assertThat(counter("used")).isEqualTo(1);
        assertThat(counter("reserved")).isZero();
        verify(planner, times(1)).plan(anyString(), anyList());
    }

    @Test void normalizedMessageRetryDoesNotPermitChangingConversation() throws Exception {
        String key = key();
        var first = message(key, "  Chăm sóc  ", 201).path("data");
        assertThat(message(key, "Chăm sóc", 201).path("data")).isEqualTo(first);
        String other = call(as(post("/agent/conversations"), actor), null, 201).at("/data/id").asString();
        call(as(post("/agent/conversations/{id}/messages", other), actor).header("Idempotency-Key", key),
                Map.of("content", "Chăm sóc"), 409);
        assertThat(counter("used")).isEqualTo(1);
        assertThat(messages()).isEqualTo(2);
        verify(planner, times(1)).plan(anyString(), anyList());
    }

    @Test void missingReadResourceRemains404AndRetriesDoNotInvokePlannerAgain() throws Exception {
        when(planner.plan(anyString(), anyList())).thenReturn(new AgentIntent("cattle.get", UUID.randomUUID().toString(), null));
        String key = key();
        var first = message(key, "Tra cứu bò", 404);
        assertThat(first.path("code").asString()).isEqualTo("RESOURCE_NOT_FOUND");
        assertThat(first.path("message").asString()).contains("BO-001");
        var replay = message(key, "Tra cứu bò", 404);
        assertThat(replay.path("code").asString()).isEqualTo("RESOURCE_NOT_FOUND");
        assertThat(replay.path("message").asString()).isEqualTo(first.path("message").asString());
        assertThat(counter("used")).isZero();
        assertThat(counter("reserved")).isZero();
        assertThat(messages()).isZero();
        verify(planner, times(1)).plan(anyString(), anyList());
    }
}
