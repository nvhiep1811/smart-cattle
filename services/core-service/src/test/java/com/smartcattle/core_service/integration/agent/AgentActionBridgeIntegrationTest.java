package com.smartcattle.core_service.integration.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest(properties = {
        "app.subscription.entitlements.mode=ENFORCE",
        "APP_AGENT_ACTIONS_ENABLED=true",
        "app.mcp.enabled=false",
        "app.proposals.delegated.creation-enabled=true"})
class AgentActionBridgeIntegrationTest extends DelegatedProposalTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Autowired ObjectMapper providerJson;
    private UUID targetCattle;
    private AtomicInteger draftCalls;

    @BeforeEach
    void initBridgeFixtures() throws Exception {
        targetCattle = cattle();
        draftCalls = new AtomicInteger();
        when(planner.plan(anyString(), anyList())).thenAnswer(invocation -> {
            String text = invocation.getArgument(0, String.class);
            if (text.startsWith("WORK")) {
                return new AgentIntent("work.list", null, null);
            }
            if (text.startsWith("CATTLE")) {
                return new AgentIntent("cattle.get", targetCattle.toString(), null);
            }
            return new AgentIntent(ReplyKind.ADVICE, "none", null, null, null, null, null, null);
        });
    }

    @Test
    void postMessageOmitsSuggestedActionByDefaultAndFiltersOptInHintsByRole() throws Exception {
        Worker worker = worker();
        String cattlePrompt = "CATTLE " + targetCattle;

        JsonNode defaultReply = postMessage(actor, conversation, key(), Map.of("content", cattlePrompt), "vi", 201)
                .path("data");
        assertThat(defaultReply.has("suggestedAction")).isFalse();
        assertThat(defaultReply.path("content").asString()).startsWith("Đã tra cứu hồ sơ bò");

        JsonNode ownerOptIn = postMessage(actor, conversation, key(),
                Map.of("content", cattlePrompt + " OPT", "includeActionSuggestion", true), "en", 201)
                .path("data");
        assertThat(ownerOptIn.has("suggestedAction")).isTrue();
        assertThat(ownerOptIn.at("/suggestedAction/toolName").asString()).isEqualTo("care_schedule.create");
        assertThat(ownerOptIn.path("suggestedAction").has("draftPrompt")).isFalse();
        UUID ownerSourceId = UUID.fromString(ownerOptIn.at("/suggestedAction/sourceMessageId").asString());
        String persistedPrompt = jdbc.queryForObject(
                "SELECT content FROM agent_messages WHERE id=? AND conversation_id=? AND role='USER'",
                String.class, ownerSourceId, conversation);
        assertThat(persistedPrompt).isEqualTo(cattlePrompt + " OPT");

        JsonNode ownerWork = postMessage(actor, conversation, key(),
                Map.of("content", "WORK owner", "includeActionSuggestion", true), "en", 201).path("data");
        assertThat(ownerWork.at("/suggestedAction/toolName").asString()).isEqualTo("work_task.create");

        // Direct AI writes are owner-only: field workers receive no self-write action suggestion.
        JsonNode workerCattle = postMessage(worker.actor(), worker.conversation(), key(),
                Map.of("content", cattlePrompt + " MEMBER", "includeActionSuggestion", true), "en", 201).path("data");
        assertThat(workerCattle.has("suggestedAction")).isFalse();

        JsonNode workerWork = postMessage(worker.actor(), worker.conversation(), key(),
                Map.of("content", "WORK worker", "includeActionSuggestion", true), "en", 201).path("data");
        assertThat(workerWork.has("suggestedAction")).isFalse();
    }

    @Test
    void replayPreservesCapturedLocaleAndOptInChoiceAndDowngradeSuppressesOwnerHint() throws Exception {
        String keyOptIn = key();
        Map<String, Object> optInBody = Map.of("content", "WORK summary", "includeActionSuggestion", true);
        JsonNode initial = postMessage(actor, conversation, keyOptIn, optInBody, "vi", 201).path("data");
        assertThat(initial.path("content").asString()).contains("công việc được giao");
        assertThat(initial.at("/suggestedAction/toolName").asString()).isEqualTo("work_task.create");

        JsonNode replayInEn = postMessage(actor, conversation, keyOptIn, optInBody, "en", 201).path("data");
        assertThat(replayInEn.path("content").asString()).isEqualTo(initial.path("content").asString());
        assertThat(replayInEn.at("/suggestedAction/toolName").asString()).isEqualTo("work_task.create");

        String keyDefault = key();
        Map<String, Object> defaultBody = Map.of("content", "WORK without hint");
        JsonNode initialDefault = postMessage(actor, conversation, keyDefault, defaultBody, "en", 201).path("data");
        assertThat(initialDefault.has("suggestedAction")).isFalse();
        JsonNode replayDefault = postMessage(actor, conversation, keyDefault, defaultBody, "vi", 201).path("data");
        assertThat(replayDefault.has("suggestedAction")).isFalse();

        jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=? AND user_id=?",
                actor.farm(), actor.user());

        JsonNode detailEn = call(as(get("/agent/conversations/{id}", conversation), actor)
                .header("Accept-Language", "en"), null, 200).at("/data/messages");
        JsonNode assistantMsg = detailEn.get(1);
        assertThat(assistantMsg.path("content").asString()).contains("assigned work tasks");
        assertThat(assistantMsg.has("suggestedAction")).isFalse();

        JsonNode pagedEn = call(as(get("/agent/conversations/{id}/messages?page=0", conversation), actor)
                .header("Accept-Language", "en"), null, 200).at("/data/items");
        for (JsonNode item : pagedEn) {
            if ("ASSISTANT".equals(item.path("role").asString())) {
                assertThat(item.has("suggestedAction")).isFalse();
            }
        }

        JsonNode replayAfterDowngrade = postMessage(actor, conversation, keyOptIn, optInBody, "en", 201).path("data");
        assertThat(replayAfterDowngrade.path("content").asString()).isEqualTo(initial.path("content").asString());
        assertThat(replayAfterDowngrade.has("suggestedAction")).isFalse();
    }

    @Test
    void actionDraftAndDelegatedDraftResolveSourceMessageIdAndRejectInvalidOrCrossScopeIds() throws Exception {
        Worker worker = worker();
        LocalDateTime at = LocalDateTime.now().minusHours(1).withSecond(0).withNano(0);
        String prompt = "CATTLE " + targetCattle + " Ghi nhận chăm sóc bò " + targetCattle
                + " lúc " + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                + " nội dung kiểm tra móng, kết quả bình thường";
        AgentActionDraftChoice.ProposeTyped expectedChoice = new AgentActionDraftChoice.ProposeTyped(
                "care_record.create", providerJson.readTree(json.writeValueAsString(Map.of(
                        "cattleId", targetCattle.toString(),
                        "performedAt", at.toString(),
                        "content", "kiểm tra móng",
                        "result", "bình thường"))));
        when(drafts.plan(anyString())).thenAnswer(invocation -> {
            assertThat(invocation.getArgument(0, String.class)).isEqualTo(prompt);
            draftCalls.incrementAndGet();
            return expectedChoice;
        });

        JsonNode ownerRead = postMessage(actor, conversation, key(),
                Map.of("content", prompt, "includeActionSuggestion", true), "en", 201).path("data");
        UUID ownerSourceId = UUID.fromString(ownerRead.at("/suggestedAction/sourceMessageId").asString());
        UUID ownerAssistantId = UUID.fromString(ownerRead.path("id").asString());

        JsonNode secondTurn = postMessage(actor, conversation, key(),
                Map.of("content", "CATTLE " + targetCattle + " second"), "en", 201).path("data");
        UUID otherOwnerMsgId = jdbc.queryForObject(
                "SELECT id FROM agent_messages WHERE conversation_id=? AND role='USER' AND id<>? ORDER BY created_at DESC LIMIT 1",
                UUID.class, conversation, ownerSourceId);
        assertThat(otherOwnerMsgId).isNotNull();

        JsonNode workerRead = postMessage(worker.actor(), worker.conversation(), key(),
                Map.of("content", prompt, "includeActionSuggestion", true), "en", 201).path("data");
        assertThat(workerRead.has("suggestedAction")).isFalse();
        UUID workerSourceId = jdbc.queryForObject(
                "SELECT id FROM agent_messages WHERE conversation_id=? AND role='USER' ORDER BY created_at DESC LIMIT 1",
                UUID.class, worker.conversation());
        assertThat(workerSourceId).isNotNull();

        call(as(post("/agent/conversations/{id}/action-drafts", conversation), actor)
                .header("Idempotency-Key", key()), Map.of(), 400);
        call(as(post("/agent/conversations/{id}/action-drafts", conversation), actor)
                .header("Idempotency-Key", key()),
                Map.of("content", prompt, "sourceMessageId", ownerSourceId.toString()), 400);
        call(as(post("/agent/conversations/{id}/action-drafts", conversation), actor)
                .header("Idempotency-Key", key()),
                Map.of("sourceMessageId", "not-a-uuid"), 400);
        call(as(post("/agent/conversations/{id}/action-drafts", conversation), actor)
                .header("Idempotency-Key", key()),
                Map.of("sourceMessageId", ownerAssistantId.toString()), 400);
        call(as(post("/agent/conversations/{id}/action-drafts", conversation), actor)
                .header("Idempotency-Key", key()),
                Map.of("sourceMessageId", workerSourceId.toString()), 404);
        assertThat(draftCalls).hasValue(0);
        assertThat(counter("used")).isEqualTo(3);

        String draftKey = key();
        JsonNode drafted = call(as(post("/agent/conversations/{id}/action-drafts", conversation), actor)
                .header("Idempotency-Key", draftKey),
                Map.of("sourceMessageId", ownerSourceId.toString()), 201).path("data");
        assertThat(drafted.path("kind").asString()).isEqualTo("PROPOSAL");
        assertThat(draftCalls).hasValue(1);
        assertThat(counter("used")).isEqualTo(4);

        JsonNode replayed = call(as(post("/agent/conversations/{id}/action-drafts", conversation), actor)
                .header("Idempotency-Key", draftKey),
                Map.of("sourceMessageId", ownerSourceId.toString()), 201).path("data");
        assertThat(replayed.at("/proposal/proposalId")).isEqualTo(drafted.at("/proposal/proposalId"));
        assertThat(draftCalls).hasValue(1);
        assertThat(counter("used")).isEqualTo(4);

        call(as(post("/agent/conversations/{id}/action-drafts", conversation), actor)
                .header("Idempotency-Key", draftKey),
                Map.of("sourceMessageId", otherOwnerMsgId.toString()), 409);
        call(as(post("/agent/conversations/{id}/action-drafts", conversation), actor)
                .header("Idempotency-Key", draftKey),
                Map.of("content", prompt + " modified"), 409);

        JsonNode delegated = call(as(post("/agent/conversations/{id}/delegated-action-drafts", worker.conversation()),
                        worker.actor()).header("Idempotency-Key", key()),
                Map.of("sourceMessageId", workerSourceId.toString()), 201).path("data");
        assertThat(delegated.path("kind").asString()).isEqualTo("PROPOSAL");
        assertThat(delegated.at("/proposal/approvalMode").asString()).isEqualTo("OWNER");
        assertThat(draftCalls).hasValue(2);

        call(as(post("/agent/conversations/{id}/delegated-action-drafts", conversation), actor)
                .header("Idempotency-Key", key()),
                Map.of("sourceMessageId", ownerSourceId.toString()), 403);
        assertThat(secondTurn.path("kind").asString()).isEqualTo("READ");
    }

    private JsonNode postMessage(Actor sender, UUID targetConversation, String idempotencyKey,
                                 Object body, String acceptLanguage, int expectedStatus) throws Exception {
        var req = as(post("/agent/conversations/{id}/messages", targetConversation), sender)
                .header("Idempotency-Key", idempotencyKey);
        if (acceptLanguage != null) {
            req.header("Accept-Language", acceptLanguage);
        }
        return call(req, body, expectedStatus);
    }
}
