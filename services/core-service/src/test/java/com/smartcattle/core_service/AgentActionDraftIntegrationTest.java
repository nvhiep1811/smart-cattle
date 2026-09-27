package com.smartcattle.core_service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.AgentActionDraftChoice;
import com.smartcattle.core_service.domain.agent.AgentActionDraftPlanner;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.flyway.default-schema=phase3a3b_draft_verify",
        "spring.jpa.properties.hibernate.default_schema=phase3a3b_draft_verify",
        "spring.datasource.hikari.schema=phase3a3b_draft_verify",
        "APP_AGENT_ACTIONS_ENABLED=true"})
@AutoConfigureMockMvc
@Transactional
class AgentActionDraftIntegrationTest {
    private static final AtomicInteger IP = new AtomicInteger();
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entityManager;
    @MockitoBean AgentActionDraftPlanner planner;

    record Actor(String token, UUID farmId, UUID userId) { }

    @Test
    void ownerDraftStoresProposalAndTwoMessagesButNeverCreatesCare() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        String code = "DRAFT-" + UUID.randomUUID();
        UUID cattle = cattle(owner, code);
        LocalDateTime at = future();
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.Propose(
                code, "Vệ sinh chuồng", at.toString(), "NORMAL"));

        String response = draft(owner, conversation, prompt(code, at), 201);
        JsonNode data = json.readTree(response).path("data");
        assertThat(data.path("kind").asText()).isEqualTo("PROPOSAL");
        assertThat(data.at("/proposal/proposedChanges/cattleId").asText()).isEqualTo(cattle.toString());
        assertThat(data.at("/proposal/confirmationStatus").asText()).isEqualTo("PENDING");
        assertThat(count("agent_action_proposals", conversation)).isEqualTo(1);
        assertThat(count("agent_messages", conversation)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class,
                owner.farmId())).isZero();
    }

    @Test
    void missingDetailsAndClinicalPromptProduceSafeExchangeWithoutProposal() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.NoAction(
                AgentActionDraftChoice.Reason.MISSING_DETAILS,
                AgentActionDraftChoice.MissingField.SCHEDULED_AT));
        JsonNode missing = json.readTree(draft(owner, conversation, "Vệ sinh BO-01 ngày mai", 201)).path("data");
        assertThat(missing.path("kind").asText()).isEqualTo("CLARIFICATION");
        assertThat(missing.path("proposal").isNull()).isTrue();
        assertThat(missing.path("message").asText()).containsIgnoringCase("ngày");

        String code = "DRAFT-" + UUID.randomUUID();
        cattle(owner, code);
        LocalDateTime at = future();
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.Propose(
                code, "Chăm sóc", at.toString(), "NORMAL"));
        JsonNode clinical = json.readTree(draft(owner, conversation,
                "Kê đơn thuốc cho " + code + " ngày " + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")), 201))
                .path("data");
        assertThat(clinical.path("kind").asText()).isEqualTo("UNSUPPORTED");
        assertThat(count("agent_action_proposals", conversation)).isZero();
        assertThat(count("agent_messages", conversation)).isEqualTo(4);
    }

    @Test
    void revokedOwnerAfterPlannerCallLeavesNoProposalOrMessages() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        when(planner.plan(anyString())).thenAnswer(invocation -> {
            jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?",
                    owner.farmId(), owner.userId());
            entityManager.clear();
            return new AgentActionDraftChoice.NoAction(AgentActionDraftChoice.Reason.UNSUPPORTED, null);
        });
        draft(owner, conversation, "Vệ sinh BO-01 ngày mai", 403);
        assertThat(count("agent_action_proposals", conversation)).isZero();
        assertThat(count("agent_messages", conversation)).isZero();
    }

    @Test
    void unavailablePlannerStoresOnlyGenericFailureExchange() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        when(planner.plan(anyString())).thenThrow(new AppException(ErrorCode.SERVICE_UNAVAILABLE, "SECRET MODEL PAYLOAD"));
        String response = draft(owner, conversation, "Vệ sinh BO-01 ngày mai", 503);
        assertThat(response).doesNotContain("SECRET MODEL PAYLOAD");
        assertThat(count("agent_action_proposals", conversation)).isZero();
        assertThat(count("agent_messages", conversation)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT content FROM agent_messages WHERE conversation_id=? AND role='ASSISTANT'",
                String.class, conversation)).doesNotContain("SECRET");
    }

    @Test
    void draftCannotAddTwoMessagesWhenConversationAlreadyHas99() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        for (int i = 0; i < 99; i++) {
            jdbc.update("INSERT INTO agent_messages(id,conversation_id,farm_id,role,content) "
                            + "VALUES (?,?,?,'USER','existing')", UUID.randomUUID(), conversation, owner.farmId());
        }
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.NoAction(
                AgentActionDraftChoice.Reason.UNSUPPORTED, null));
        draft(owner, conversation, "Vệ sinh BO-01 ngày mai", 409);
        assertThat(count("agent_messages", conversation)).isEqualTo(99);
        assertThat(count("agent_action_proposals", conversation)).isZero();
        jdbc.update("INSERT INTO agent_messages(id,conversation_id,farm_id,role,content) "
                        + "VALUES (?,?,?,'USER','existing')", UUID.randomUUID(), conversation, owner.farmId());
        draft(owner, conversation, "Vệ sinh BO-01 ngày mai", 409);
        assertThat(count("agent_messages", conversation)).isEqualTo(100);
    }

    @Test
    void foreignConversationAndWorkerMembershipCannotDraft() throws Exception {
        Actor owner = owner();
        Actor other = owner();
        UUID conversation = conversation(owner);
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.NoAction(
                AgentActionDraftChoice.Reason.UNSUPPORTED, null));
        draft(other, owner.farmId(), conversation, "Vệ sinh BO-01 ngày mai", 403);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) "
                        + "VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), owner.farmId(), other.userId());
        entityManager.clear();
        draft(other, owner.farmId(), conversation, "Vệ sinh BO-01 ngày mai", 403);
        draft(other, other.farmId(), conversation, "Vệ sinh BO-01 ngày mai", 404);
        assertThat(count("agent_messages", conversation)).isZero();
        assertThat(count("agent_action_proposals", conversation)).isZero();
    }

    @Test
    void draftRejectsMalformedAndUnexpectedRequestFields() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        String[] invalidBodies = {
                "{}", "{\"content\":\"\"}", "{\"content\":null}",
                "{\"content\":25}", "{\"content\":\"x\",\"farmId\":\"forged\"}",
                json.writeValueAsString(Map.of("content", "x".repeat(2001))),
                json.writeValueAsString(Map.of("content", "Vệ sinh\0chuồng"))
        };
        for (String body : invalidBodies) {
            mvc.perform(post("/agent/conversations/{id}/action-drafts", conversation)
                            .with(request -> { request.setRemoteAddr("198.51.100." + IP.incrementAndGet()); return request; })
                            .header("Authorization", "Bearer " + owner.token())
                            .header("X-Farm-Id", owner.farmId())
                            .contentType("application/json").content(body))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(post("/agent/conversations/{id}/action-drafts", conversation)
                        .with(request -> { request.setRemoteAddr("198.51.100." + IP.incrementAndGet()); return request; })
                        .header("Authorization", "Bearer " + owner.token())
                        .contentType("application/json").content("{\"content\":\"Vệ sinh BO-01\"}"))
                .andExpect(status().isBadRequest());
        assertThat(count("agent_messages", conversation)).isZero();
        assertThat(count("agent_action_proposals", conversation)).isZero();
    }

    private String draft(Actor actor, UUID conversation, String content, int expectedStatus) throws Exception {
        return draft(actor, actor.farmId(), conversation, content, expectedStatus);
    }

    private String draft(Actor actor, UUID selectedFarm, UUID conversation,
                         String content, int expectedStatus) throws Exception {
        return mvc.perform(post("/agent/conversations/{id}/action-drafts", conversation)
                        .with(request -> { request.setRemoteAddr("198.51.100." + IP.incrementAndGet()); return request; })
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", selectedFarm)
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("content", content))))
                .andExpect(status().is(expectedStatus)).andReturn().getResponse().getContentAsString();
    }

    private int count(String table, UUID conversation) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE conversation_id=?",
                Integer.class, conversation);
    }

    private String prompt(String code, LocalDateTime at) {
        return "Vệ sinh chuồng cho " + code + " ngày " + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
    }

    private LocalDateTime future() {
        return LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(2).withSecond(0).withNano(0);
    }

    private Actor owner() throws Exception {
        String name = "draft_" + UUID.randomUUID().toString().replace("-", "");
        String response = mvc.perform(post("/onboarding/farms")
                        .with(request -> { request.setRemoteAddr(name); return request; })
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("username", name, "email", name + "@example.test",
                                "password", "StrongPass!123", "farmName", name))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        JsonNode data = json.readTree(response).path("data");
        return new Actor(data.path("token").asText(),
                UUID.fromString(data.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(data.at("/user/id").asText()));
    }

    private UUID conversation(Actor actor) throws Exception {
        String response = mvc.perform(post("/agent/conversations")
                        .with(request -> { request.setRemoteAddr(UUID.randomUUID().toString()); return request; })
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(response).at("/data/id").asText());
    }

    private UUID cattle(Actor actor, String code) throws Exception {
        String response = mvc.perform(post("/cattle")
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("code", code, "breed", "Brahman",
                                "sex", "MALE", "birthDate", "2024-01-01", "source", "Purchased",
                                "entryDate", "2026-01-01", "purchasePrice", 1000,
                                "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(response).at("/data/id").asText());
    }
}
