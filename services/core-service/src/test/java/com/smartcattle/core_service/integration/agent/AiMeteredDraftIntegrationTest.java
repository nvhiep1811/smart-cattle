package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class AiMeteredDraftIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Test void draftClarificationAndUnsupportedCountOnce() throws Exception {
        String key = key();
        var clarification = draft(key, "Tạo lịch chăm sóc", 201).path("data");
        assertThat(clarification.path("kind").asString()).isEqualTo("CLARIFICATION");
        assertThat(draft(key, "Tạo lịch chăm sóc", 201).path("data")).isEqualTo(clarification);
        when(drafts.plan(anyString())).thenReturn(new AgentActionDraftChoice.NoAction(AgentActionDraftChoice.Reason.UNSUPPORTED, null));
        String unsupportedKey = key();
        var unsupported = draft(unsupportedKey, "Yêu cầu khác", 201).path("data");
        assertThat(unsupported.path("kind").asString()).isEqualTo("UNSUPPORTED");
        assertThat(draft(unsupportedKey, "Yêu cầu khác", 201).path("data")).isEqualTo(unsupported);
        assertThat(counter("used")).isEqualTo(2);
        assertThat(counter("reserved")).isZero();
        assertThat(messages()).isEqualTo(4);
        verify(drafts, times(2)).plan(anyString());
    }

    @Test void proposalConfirmationConsumesNoExtraUnit() throws Exception {
        String prompt = proposalPrompt(false);
        String key = key();
        var proposed = draft(key, prompt, 201).path("data");
        assertThat(proposed.path("kind").asString()).isEqualTo("PROPOSAL");
        String id = proposed.at("/proposal/proposalId").asString();
        assertThat(draft(key, prompt, 201).path("data")).isEqualTo(proposed);
        call(as(post("/agent/action-proposals/{id}/confirm", id), actor), null, 200);
        assertThat(counter("used")).isEqualTo(1);
        assertThat(counter("reserved")).isZero();
        assertThat(messages()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE farm_id=?", Long.class, actor.farm())).isEqualTo(1);
        verify(drafts, times(1)).plan(anyString());
    }

    @Test void admittedDraftCompletesAcrossDowngradeAndRetryDoesNotCreateAnotherProposal() throws Exception {
        String prompt = proposalPrompt(true);
        String key = key();
        var proposed = draft(key, prompt, 201).path("data");
        assertThat(proposed.path("kind").asString()).isEqualTo("PROPOSAL");
        assertThat(draft(key, prompt, 201).path("data")).isEqualTo(proposed);
        draft(key(), prompt, 403);
        assertThat(counter("used")).isEqualTo(1);
        assertThat(messages()).isEqualTo(2);
        verify(drafts, times(1)).plan(anyString());
    }

    @Test void messageAndDraftShareOnePoolAndOneKeyCannotChangeOperationKind() throws Exception {
        policy(1, true);
        String key = key();
        message(key, "Chăm sóc", 201);
        draft(key, "Chăm sóc", 409);
        assertThat(draft(key(), "Chăm sóc", 409).path("code").asString()).isEqualTo("AI_USAGE_LIMIT_EXCEEDED");
        assertThat(counter("used")).isEqualTo(1);
        assertThat(messages()).isEqualTo(2);
        verify(drafts, times(0)).plan(anyString());
    }

    @Test void privatePromptAndMissingKeyDoNotWriteDraftHistory() throws Exception {
        draft(null, "Chăm sóc", 400);
        draft(key(), "password=secret-password", 400);
        assertThat(messages()).isZero();
        assertThat(counter("reserved")).isZero();
        verify(drafts, times(0)).plan(anyString());
    }

    @Test void definitiveDraftFailureReplaysWithoutChargeOrAnotherFailureExchange() throws Exception {
        when(drafts.plan(anyString())).thenThrow(new AiProviderFailure(
                ErrorCode.SERVICE_UNAVAILABLE, AiFailureEvidence.COMPLETE_NO_RESULT));
        String key = key();
        draft(key, "Chăm sóc", 503);
        draft(key, "Chăm sóc", 503);
        assertThat(counter("used")).isZero();
        assertThat(counter("reserved")).isZero();
        assertThat(messages()).isEqualTo(2);
        assertFailedReply();
        verify(drafts, times(1)).plan(anyString());
    }

    @Test void uncertainDraftFailureRetainsReservationAndNeverRedispatches() throws Exception {
        when(drafts.plan(anyString())).thenThrow(new AiProviderFailure(
                ErrorCode.SERVICE_UNAVAILABLE, AiFailureEvidence.UNKNOWN));
        String key = key();
        draft(key, "Chăm sóc", 503);
        assertThat(draft(key, "Chăm sóc", 409).path("code").asString()).isEqualTo("AI_REQUEST_IN_PROGRESS");
        assertThat(counter("used")).isZero();
        assertThat(counter("reserved")).isEqualTo(1);
        assertThat(messages()).isEqualTo(2);
        assertFailedReply();
        verify(drafts, times(1)).plan(anyString());
    }

    private void assertFailedReply() {
        assertThat(jdbc.queryForObject(
                "SELECT reply_kind FROM agent_messages WHERE farm_id=? AND role='ASSISTANT'",
                String.class, actor.farm())).isEqualTo("FAILURE");
    }

    @Test void draftRevocationDuringPlanningPreventsAllBusinessPersistence() throws Exception {
        when(drafts.plan(anyString())).thenAnswer(call -> {
            jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?", actor.farm(), actor.user());
            return new AgentActionDraftChoice.NoAction(AgentActionDraftChoice.Reason.UNSUPPORTED, null);
        });
        String key = key();
        draft(key, "Chăm sóc", 403);
        draft(key, "Chăm sóc", 403);
        assertThat(counter("used")).isZero();
        assertThat(counter("reserved")).isZero();
        assertThat(messages()).isZero();
        verify(drafts, times(1)).plan(anyString());
    }

    @Test void normalizedDraftRetryIgnoresLaterHistoryButRejectsDifferentPrompt() throws Exception {
        String key = key();
        var first = draft(key, "  Chăm sóc  ", 201).path("data");
        for (int i = 0; i < 12; i++) message(key(), "Tra cứu " + i, 201);
        assertThat(draft(key, "Chăm sóc", 201).path("data")).isEqualTo(first);
        draft(key, "Chăm sóc khác", 409);
        assertThat(counter("used")).isEqualTo(13);
        assertThat(messages()).isEqualTo(26);
        verify(drafts, times(1)).plan(anyString());
    }

    private String proposalPrompt(boolean downgradeDuringPlanning) throws Exception {
        String code = "Q-" + UUID.randomUUID();
        call(as(post("/cattle"), actor).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("code", code, "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01",
                        "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000,
                        "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"), 201);
        LocalDateTime at = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(2).withSecond(0).withNano(0);
        when(drafts.plan(anyString())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            if (downgradeDuringPlanning) policy(0, false);
            return new AgentActionDraftChoice.Propose(code, "Vệ sinh chuồng", at.toString(), "NORMAL", 30);
        });
        return "Bò " + code + " cần vệ sinh chuồng lúc " + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) + " trong 30 phút";
    }
}
