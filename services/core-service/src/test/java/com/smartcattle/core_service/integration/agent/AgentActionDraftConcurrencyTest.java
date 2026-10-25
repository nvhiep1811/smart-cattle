package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftPlanner;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.CreateRequest;
import com.smartcattle.core_service.domain.business_tool.proposal.ProposalRepository;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.junit.jupiter.api.AfterAll;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.flyway.default-schema=phase3a3b_concurrency_verify",
        "spring.jpa.properties.hibernate.default_schema=phase3a3b_concurrency_verify",
        "spring.datasource.hikari.schema=phase3a3b_concurrency_verify",
        "APP_AGENT_ACTIONS_ENABLED=true"})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AgentActionDraftConcurrencyTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanupSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    private static final AtomicInteger IP = new AtomicInteger();
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean(answers = Answers.CALLS_REAL_METHODS) AgentActionDraftPlanner planner;
    @MockitoSpyBean ProposalRepository proposals;

    record Actor(String token, UUID farmId) { }

    @Test
    void twoConcurrentDraftsAt98MessagesNeverExceed100() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        fill(owner, conversation, 98);
        CountDownLatch reachedPlanner = new CountDownLatch(2);
        CountDownLatch releasePlanner = new CountDownLatch(1);
        when(planner.plan(anyString())).thenAnswer(invocation -> {
            reachedPlanner.countDown();
            if (!releasePlanner.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("planner barrier timed out");
            return new AgentActionDraftChoice.NoAction(AgentActionDraftChoice.Reason.UNSUPPORTED, null);
        });
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> statusCode(owner, conversation, "Chăm sóc BO-01"));
            var second = executor.submit(() -> statusCode(owner, conversation, "Vệ sinh BO-01"));
            assertThat(reachedPlanner.await(10, TimeUnit.SECONDS)).isTrue();
            releasePlanner.countDown();
            assertThat(List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(201, 409);
        } finally {
            releasePlanner.countDown();
        }
        assertThat(messageCount(conversation)).isEqualTo(100);
        assertThat(proposalCount(conversation)).isZero();
    }

    @Test
    void failedProposalInsertRollsBackPreviouslyInsertedDraftMessages() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        String code = "ROLLBACK-" + UUID.randomUUID();
        cattle(owner, code);
        LocalDateTime at = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"))
                .plusDays(2).withSecond(0).withNano(0);
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.Propose(
                code, "Vệ sinh chuồng", at.toString(), "NORMAL", 30));
        doThrow(new IllegalStateException("injected proposal failure"))
                .when(proposals).create(any(UUID.class), any(UUID.class), any(UUID.class), any(CreateRequest.class));
        String prompt = "Vệ sinh chuồng cho " + code + " ngày "
                + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) + " trong 30 phút";
        // The quota SQL boundary sanitizes repository/transaction failures as 503.
        assertThat(statusCode(owner, conversation, prompt)).isEqualTo(503);
        assertThat(messageCount(conversation)).isZero();
        assertThat(proposalCount(conversation)).isZero();
        assertThat(jdbc.queryForObject("SELECT coalesce(sum(used),0) FROM farm_ai_usage_buckets WHERE farm_id=?",
                Long.class, owner.farmId())).isZero();
        assertThat(jdbc.queryForObject("SELECT coalesce(sum(reserved),0) FROM farm_ai_usage_buckets WHERE farm_id=?",
                Long.class, owner.farmId())).isZero();
        assertThat(jdbc.queryForObject("SELECT state FROM farm_ai_operations WHERE farm_id=?",
                String.class, owner.farmId())).isEqualTo("FAILED");
    }

    @Test
    void plannerFailurePersistsOnlySanitizedExchangeDespiteHttp503() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        when(planner.plan(anyString())).thenThrow(new AppException(ErrorCode.SERVICE_UNAVAILABLE,
                "untrusted Gemini body"));
        assertThat(statusCode(owner, conversation, "Vệ sinh BO-01 ngày mai")).isEqualTo(503);
        assertThat(messageCount(conversation)).isEqualTo(2);
        assertThat(proposalCount(conversation)).isZero();
        assertThat(jdbc.queryForObject("SELECT content FROM agent_messages WHERE conversation_id=? AND role='ASSISTANT'",
                String.class, conversation)).doesNotContain("Gemini");
    }

    private int statusCode(Actor actor, UUID conversation, String content) throws Exception {
        return mvc.perform(post("/agent/conversations/{id}/action-drafts", conversation)
                        .header("Idempotency-Key", AgentRetryTestFixtures.key())
                        .with(request -> { request.setRemoteAddr("203.0.113." + IP.incrementAndGet()); return request; })
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("content", content))))
                .andReturn().getResponse().getStatus();
    }

    private int messageCount(UUID conversation) {
        return jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?",
                Integer.class, conversation);
    }

    private int proposalCount(UUID conversation) {
        return jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE conversation_id=?",
                Integer.class, conversation);
    }

    private void fill(Actor actor, UUID conversation, int count) {
        for (int i = 0; i < count; i++) {
            jdbc.update("INSERT INTO agent_messages(id,conversation_id,farm_id,role,content) "
                            + "VALUES (?,?,?,'USER','existing')", UUID.randomUUID(), conversation, actor.farmId());
        }
    }

    private Actor owner() throws Exception {
        String name = "draft_concurrent_" + UUID.randomUUID().toString().replace("-", "");
        String response = mvc.perform(post("/test/farms")
                        .with(request -> { request.setRemoteAddr(name); return request; })
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("username", name, "email", name + "@example.test",
                                "password", "StrongPass!123", "farmName", name))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        JsonNode data = json.readTree(response).path("data");
        return new Actor(data.path("token").asText(),
                UUID.fromString(data.at("/user/memberships/0/farmId").asText()));
    }

    private UUID conversation(Actor actor) throws Exception {
        String response = mvc.perform(post("/agent/conversations")
                        .with(request -> { request.setRemoteAddr(UUID.randomUUID().toString()); return request; })
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(response).at("/data/id").asText());
    }

    private void cattle(Actor actor, String code) throws Exception {
        mvc.perform(post("/cattle")
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("code", code, "breed", "Brahman",
                                "sex", "MALE", "birthDate", "2024-01-01", "source", "Purchased",
                                "entryDate", "2026-01-01", "purchasePrice", 1000,
                                "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"))))
                .andExpect(status().isCreated());
    }
}
