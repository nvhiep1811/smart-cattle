package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Actor;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase.Worker;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.subscription.entitlements.mode=ENFORCE",
        "APP_AGENT_ACTIONS_ENABLED=true",
        "app.mcp.enabled=false",
        "app.proposals.delegated.creation-enabled=true"
})
class AgentProviderFailureContractIntegrationTest extends DelegatedProposalTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();

    @DynamicPropertySource
    static void schema(DynamicPropertyRegistry registry) {
        SCHEMA.bind(registry);
    }

    @AfterAll
    static void cleanup(@Autowired JdbcTemplate jdbc) {
        SCHEMA.drop(jdbc);
    }

    @Test
    void rateLimitedAndCircuitOpenMessagesReturnLocalized503WithBoundedRetryAfterAndCleanReplay() throws Exception {
        doThrow(new AiProviderFailure(ErrorCode.AI_PROVIDER_RATE_LIMITED, AiFailureEvidence.COMPLETE_NO_RESULT, 25))
                .when(planner).plan(anyString(), anyList());

        String rateLimitKey = key();
        JsonNode rateLimitedVi = postAgentJson(actor, "/agent/conversations/{id}/messages", conversation,
                rateLimitKey, "vi", "Có bao nhiêu bò", 503, "25", true);
        assertThat(rateLimitedVi.path("code").asString()).isEqualTo("AI_PROVIDER_RATE_LIMITED");
        assertThat(rateLimitedVi.path("message").asString())
                .isEqualTo("Dịch vụ AI tạm thời quá tải. Vui lòng thử lại sau.");

        JsonNode rateLimitedReplayEn = postAgentJson(actor, "/agent/conversations/{id}/messages", conversation,
                rateLimitKey, "en", "Có bao nhiêu bò", 503, null, true);
        assertThat(rateLimitedReplayEn.path("code").asString()).isEqualTo("AI_PROVIDER_RATE_LIMITED");
        assertThat(rateLimitedReplayEn.path("message").asString())
                .isEqualTo("AI service is temporarily busy. Please try again later.");
        assertThat(counter("used")).isZero();
        assertThat(counter("reserved")).isZero();
        assertThat(messages()).isEqualTo(2);
        verify(planner, times(1)).plan(anyString(), anyList());

        doThrow(new AiProviderFailure(ErrorCode.AI_PROVIDER_CIRCUIT_OPEN, AiFailureEvidence.NO_DISPATCH, 18))
                .when(planner).plan(anyString(), anyList());

        String circuitKey = key();
        JsonNode circuitEn = postAgentJson(actor, "/agent/conversations/{id}/messages", conversation,
                circuitKey, "en", "Báo cáo tổng đàn", 503, "18", true);
        assertThat(circuitEn.path("code").asString()).isEqualTo("AI_PROVIDER_CIRCUIT_OPEN");
        assertThat(circuitEn.path("message").asString())
                .isEqualTo("AI service is temporarily unavailable while recovering. Please try again shortly.");

        JsonNode circuitReplayVi = postAgentJson(actor, "/agent/conversations/{id}/messages", conversation,
                circuitKey, "vi", "Báo cáo tổng đàn", 503, null, true);
        assertThat(circuitReplayVi.path("code").asString()).isEqualTo("AI_PROVIDER_CIRCUIT_OPEN");
        assertThat(circuitReplayVi.path("message").asString())
                .isEqualTo("Dịch vụ AI tạm thời gián đoạn và đang khôi phục. Vui lòng thử lại sau ít phút.");
        assertThat(counter("used")).isZero();
        assertThat(counter("reserved")).isZero();
        assertThat(messages()).isEqualTo(4);
        verify(planner, times(2)).plan(anyString(), anyList());
    }

    @Test
    void plainProviderAppExceptionIsSanitizedWithoutLeakingInternalMessageAndRetainsUncertainReservation()
            throws Exception {
        doThrow(new AppException(ErrorCode.AI_PROVIDER_RATE_LIMITED, "sk-live-secret upstream body: quota exhausted"))
                .when(planner).plan(anyString(), anyList());

        String key = key();
        JsonNode first = postAgentJson(actor, "/agent/conversations/{id}/messages", conversation,
                key, "en", "Kiểm tra đàn", 503, null, true);
        assertThat(first.path("code").asString()).isEqualTo("AI_PROVIDER_RATE_LIMITED");
        assertThat(first.path("message").asString())
                .isEqualTo("AI service is temporarily busy. Please try again later.");
        assertThat(first.toString()).doesNotContain("sk-live-secret", "upstream body", "quota exhausted");

        JsonNode replay = postAgentJson(actor, "/agent/conversations/{id}/messages", conversation,
                key, "en", "Kiểm tra đàn", 409, null, false);
        assertThat(replay.path("code").asString()).isEqualTo("AI_REQUEST_IN_PROGRESS");
        assertThat(counter("used")).isZero();
        assertThat(counter("reserved")).isEqualTo(1);
        verify(planner, times(1)).plan(anyString(), anyList());
    }

    @Test
    void serviceUnavailableNeverEmitsRetryAfterAndRespectsEvidenceReplayRules() throws Exception {
        doThrow(new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE, AiFailureEvidence.COMPLETE_NO_RESULT, 42))
                .when(planner).plan(anyString(), anyList());

        String terminalKey = key();
        JsonNode terminalFirst = postAgentJson(actor, "/agent/conversations/{id}/messages", conversation,
                terminalKey, "vi", "Xem đàn bò", 503, null, true);
        assertThat(terminalFirst.path("code").asString()).isEqualTo("SERVICE_UNAVAILABLE");
        assertThat(terminalFirst.at("/data/retryKeyPolicy").isMissingNode()).isTrue();
        assertThat(terminalFirst.path("message").asString())
                .isEqualTo("Dịch vụ tạm thời gián đoạn. Vui lòng thử lại sau.");

        JsonNode terminalReplay = postAgentJson(actor, "/agent/conversations/{id}/messages", conversation,
                terminalKey, "en", "Xem đàn bò", 503, null, true);
        assertThat(terminalReplay.path("code").asString()).isEqualTo("SERVICE_UNAVAILABLE");
        assertThat(terminalReplay.at("/data/retryKeyPolicy").asString()).isEqualTo("NEW_KEY");
        assertThat(terminalReplay.path("message").asString())
                .isEqualTo("Service temporarily unavailable. Please try again later.");
        assertThat(counter("used")).isZero();
        assertThat(counter("reserved")).isZero();

        doThrow(new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE, AiFailureEvidence.UNKNOWN))
                .when(planner).plan(anyString(), anyList());

        String uncertainKey = key();
        JsonNode uncertainFirst = postAgentJson(actor, "/agent/conversations/{id}/messages", conversation,
                uncertainKey, "en", "Xem đàn bò", 503, null, true);
        assertThat(uncertainFirst.path("code").asString()).isEqualTo("SERVICE_UNAVAILABLE");
        assertThat(uncertainFirst.at("/data/retryKeyPolicy").isMissingNode()).isTrue();

        JsonNode uncertainReplay = postAgentJson(actor, "/agent/conversations/{id}/messages", conversation,
                uncertainKey, "en", "Xem đàn bò", 409, null, false);
        assertThat(uncertainReplay.path("code").asString()).isEqualTo("AI_REQUEST_IN_PROGRESS");
        assertThat(counter("used")).isZero();
        assertThat(counter("reserved")).isEqualTo(1);
        verify(planner, times(2)).plan(anyString(), anyList());
    }

    @Test
    void adviceModeFallsBackSafelyOnProviderRateLimitAndReplaysWithoutExtraCharge() throws Exception {
        doReturn(advice()).when(planner).plan(anyString(), anyList());
        doThrow(new AiProviderFailure(ErrorCode.AI_PROVIDER_RATE_LIMITED, AiFailureEvidence.COMPLETE_NO_RESULT, 30))
                .when(generator).generate(any());

        String key = key();
        JsonNode first = postAgentJson(actor, "/agent/conversations/{id}/messages", conversation,
                key, "vi", "Tư vấn khẩu phần ăn", 201, null, true).path("data");
        assertThat(first.path("kind").asString()).isEqualTo("ADVICE");
        assertThat(first.at("/data/generation").asString()).isEqualTo("FALLBACK");

        JsonNode replay = postAgentJson(actor, "/agent/conversations/{id}/messages", conversation,
                key, "vi", "Tư vấn khẩu phần ăn", 201, null, true).path("data");
        assertThat(replay).isEqualTo(first);
        assertThat(counter("used")).isEqualTo(1);
        assertThat(counter("reserved")).isZero();
        verify(generator, times(1)).generate(any());
    }

    @Test
    void actionDraftsAndDelegatedDraftsShareLocalized503RetryAfterAndCleanReplayContract() throws Exception {
        doThrow(new AiProviderFailure(ErrorCode.AI_PROVIDER_CIRCUIT_OPEN, AiFailureEvidence.NO_DISPATCH, 15))
                .when(drafts).plan(anyString());

        String ownerDraftKey = key();
        JsonNode ownerFirst = postAgentJson(actor, "/agent/conversations/{id}/action-drafts", conversation,
                ownerDraftKey, "en", "Tạo lịch chăm sóc bò C-01", 503, "15", true);
        assertThat(ownerFirst.path("code").asString()).isEqualTo("AI_PROVIDER_CIRCUIT_OPEN");
        assertThat(ownerFirst.path("message").asString())
                .isEqualTo("AI service is temporarily unavailable while recovering. Please try again shortly.");

        JsonNode ownerReplay = postAgentJson(actor, "/agent/conversations/{id}/action-drafts", conversation,
                ownerDraftKey, "vi", "Tạo lịch chăm sóc bò C-01", 503, null, true);
        assertThat(ownerReplay.path("code").asString()).isEqualTo("AI_PROVIDER_CIRCUIT_OPEN");
        assertThat(ownerReplay.path("message").asString())
                .isEqualTo("Dịch vụ AI tạm thời gián đoạn và đang khôi phục. Vui lòng thử lại sau ít phút.");
        verify(drafts, times(1)).plan(anyString());

        Worker worker = worker();
        doThrow(new AiProviderFailure(ErrorCode.AI_PROVIDER_RATE_LIMITED, AiFailureEvidence.COMPLETE_NO_RESULT, 22))
                .when(drafts).plan(anyString());

        String workerDraftKey = key();
        JsonNode workerFirst = postAgentJson(worker.actor(), "/agent/conversations/{id}/delegated-action-drafts",
                worker.conversation(), workerDraftKey, "vi", "Đề xuất lịch tiêm phòng", 503, "22", true);
        assertThat(workerFirst.path("code").asString()).isEqualTo("AI_PROVIDER_RATE_LIMITED");
        assertThat(workerFirst.path("message").asString())
                .isEqualTo("Dịch vụ AI tạm thời quá tải. Vui lòng thử lại sau.");

        JsonNode workerReplay = postAgentJson(worker.actor(), "/agent/conversations/{id}/delegated-action-drafts",
                worker.conversation(), workerDraftKey, "en", "Đề xuất lịch tiêm phòng", 503, null, true);
        assertThat(workerReplay.path("code").asString()).isEqualTo("AI_PROVIDER_RATE_LIMITED");
        assertThat(workerReplay.path("message").asString())
                .isEqualTo("AI service is temporarily busy. Please try again later.");
        assertThat(counter("used")).isZero();
        assertThat(counter("reserved")).isZero();
        verify(drafts, times(2)).plan(anyString());
    }

    private JsonNode postAgentJson(Actor selected, String uriTemplate, UUID conversationId, String idempotencyKey,
                                   String language, String content, int expectedStatus, String expectedRetryAfter,
                                   boolean assertNoRetryAfterWhenNull)
            throws Exception {
        var request = as(post(uriTemplate, conversationId), selected)
                .header("Idempotency-Key", idempotencyKey)
                .header(HttpHeaders.ACCEPT_LANGUAGE, language)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("content", content)));
        var actions = mvc.perform(request).andExpect(status().is(expectedStatus));
        if (expectedRetryAfter != null) {
            actions.andExpect(header().string(HttpHeaders.RETRY_AFTER, expectedRetryAfter));
        } else if (assertNoRetryAfterWhenNull) {
            actions.andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER));
        }
        MvcResult result = actions.andReturn();
        return json.readTree(result.getResponse().getContentAsString());
    }
}
