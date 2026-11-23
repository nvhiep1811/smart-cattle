package com.smartcattle.core_service.integration.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.agent.planning.AgentIntentPlanner;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Context;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolReadDispatcher;
import com.smartcattle.core_service.domain.reporting.service.FeedingReportService;
import com.smartcattle.core_service.domain.reporting.service.FinancialSummaryService;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.flyway.default-schema=agent_a01_boundary",
        "spring.jpa.properties.hibernate.default_schema=agent_a01_boundary",
        "spring.datasource.hikari.schema=agent_a01_boundary"})
@AutoConfigureMockMvc
@Import(AgentPublicReadBoundaryIntegrationTest.McpBridge.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AgentPublicReadBoundaryIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();

    @DynamicPropertySource
    static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }

    @AfterAll
    static void cleanupSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @TestConfiguration
    static class PlannerFixture {
        @Bean
        @Primary
        AgentIntentPlanner publicBoundaryPlanner() {
            return message -> {
                if (message.startsWith("get ")) {
                    return new AgentIntent("cattle.get", message.substring(4), null);
                }
                if (message.startsWith("list ")) {
                    return new AgentIntent("cattle.list", null, message.substring(5));
                }
                if (message.startsWith("growth ")) {
                    return new AgentIntent("cattle.growth", message.substring(7), null);
                }
                if (message.startsWith("history ")) {
                    return new AgentIntent(ReplyKind.READ, "cattle.history", message.substring(8),
                            null, null, null, null, null);
                }
                if ("profit-missing-date".equals(message)) {
                    return new AgentIntent(ReplyKind.CLARIFICATION, "finance.summary",
                            null, null, null, null, null, "DATE");
                }
                if ("feeding-report-missing-date".equals(message)) {
                    return new AgentIntent(ReplyKind.CLARIFICATION, "feeding.report",
                            null, null, null, null, null, "DATE");
                }
                if (message.startsWith("finance ")) {
                    return new AgentIntent(ReplyKind.READ, "finance.summary", null, null,
                            "2026-01-01", "2026-02-01", null, null);
                }
                return new AgentIntent("none", null, null);
            };
        }
    }

    @RestController
    static class McpBridge {
        private final BusinessToolReadDispatcher dispatcher;
        private final JsonMapper jackson3 = JsonMapper.builder().build();

        McpBridge(BusinessToolReadDispatcher dispatcher) {
            this.dispatcher = dispatcher;
        }

        @PostMapping("/test/a01/mcp-read")
        Object read(@AuthenticationPrincipal User user,
                    @RequestHeader("X-Farm-Id") UUID farmId,
                    @RequestBody Map<String, Object> body) {
            String toolName = String.valueOf(body.get("name"));
            var arguments = jackson3.valueToTree(body.get("arguments"));
            return dispatcher.read(new Context(user.getId(), farmId, "a01-mcp", Set.of("mcp.read")),
                    toolName, arguments);
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entityManager;
    @MockitoSpyBean FinancialSummaryService financialSummary;
    @MockitoSpyBean FeedingReportService feedingReport;

    private record Actor(String token, UUID farmId, UUID userId) { }

    private RequestPostProcessor uniqueIp() {
        return request -> {
            request.setRemoteAddr("a01-boundary-" + UUID.randomUUID());
            return request;
        };
    }

    private Actor registerOwner() throws Exception {
        String name = "a01_" + UUID.randomUUID().toString().replace("-", "");
        String body = json.writeValueAsString(Map.of(
                "username", name,
                "email", name + "@example.test",
                "password", "StrongPass!123",
                "farmName", name));
        String response = mvc.perform(post("/test/farms")
                        .with(request -> { request.setRemoteAddr(name); return request; })
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        JsonNode data = json.readTree(response).path("data");
        return new Actor(
                data.path("token").asText(),
                UUID.fromString(data.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(data.at("/user/id").asText()));
    }

    private Actor addWorker(UUID farmId) throws Exception {
        Actor account = registerOwner();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), farmId, account.userId());
        entityManager.clear();
        return new Actor(account.token(), farmId, account.userId());
    }

    private String createPrivateCattleWithGrowth(Actor owner, String code) throws Exception {
        String created = mvc.perform(post("/cattle")
                        .header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId())
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of(
                                "code", code,
                                "breed", "Brahman",
                                "sex", "FEMALE",
                                "birthDate", "2024-01-01",
                                "source", "PRIVATE_SUPPLIER",
                                "entryDate", "2026-01-01",
                                "purchasePrice", 12345678,
                                "initialWeightKg", 200,
                                "initialHealthStatus", "HEALTHY",
                                "note", "PRIVATE_NOTE"))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String cattleId = json.readTree(created).at("/data/id").asText();

        mvc.perform(post("/cattle/" + cattleId + "/growth-records")
                        .header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId())
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of(
                                "measuredAt", "2026-01-10T08:00:00",
                                "weightKg", 215,
                                "note", "PRIVATE_NOTE"))))
                .andExpect(status().isCreated());
        return cattleId;
    }

    private String createConversation(Actor actor) throws Exception {
        String created = mvc.perform(post("/agent/conversations")
                        .with(uniqueIp())
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(created).at("/data/id").asText();
    }

    @Test
    void agentReadsReplayHistoryAndMcpNeverLeakPrivateCattleFields() throws Exception {
        Actor owner = registerOwner();
        String cattleId = createPrivateCattleWithGrowth(owner, "PUB-COW-01");
        String conversationId = createConversation(owner);

        for (String prompt : java.util.List.of(
                "get " + cattleId,
                "list PUB-COW-01",
                "growth " + cattleId,
                "history " + cattleId)) {
            String key = AgentRetryTestFixtures.key();
            String first = mvc.perform(post("/agent/conversations/" + conversationId + "/messages")
                            .header("Idempotency-Key", key)
                            .with(uniqueIp())
                            .header("Authorization", "Bearer " + owner.token())
                            .header("X-Farm-Id", owner.farmId())
                            .contentType("application/json")
                            .content(json.writeValueAsString(Map.of("content", prompt))))
                    .andExpect(status().isCreated())
                    .andReturn().getResponse().getContentAsString();
            assertNoPrivateFields(first);

            String replay = mvc.perform(post("/agent/conversations/" + conversationId + "/messages")
                            .header("Idempotency-Key", key)
                            .with(uniqueIp())
                            .header("Authorization", "Bearer " + owner.token())
                            .header("X-Farm-Id", owner.farmId())
                            .contentType("application/json")
                            .content(json.writeValueAsString(Map.of("content", prompt))))
                    .andExpect(status().isCreated())
                    .andReturn().getResponse().getContentAsString();
            assertNoPrivateFields(replay);
        }

        String conversation = mvc.perform(get("/agent/conversations/" + conversationId)
                        .header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertNoPrivateFields(conversation);

        String paged = mvc.perform(get("/agent/conversations/" + conversationId + "/messages")
                        .header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertNoPrivateFields(paged);

        for (Map<String, Object> mcpCall : java.util.List.<Map<String, Object>>of(
                Map.of("name", "cattle.get", "arguments", Map.of("resourceId", cattleId)),
                Map.of("name", "cattle.list", "arguments", Map.of("search", "PUB-COW-01")),
                Map.of("name", "cattle.growth", "arguments", Map.of("resourceId", cattleId)),
                Map.of("name", "cattle.history", "arguments", Map.of("resourceId", cattleId)))) {
            String mcpBody = mvc.perform(post("/test/a01/mcp-read")
                            .header("Authorization", "Bearer " + owner.token())
                            .header("X-Farm-Id", owner.farmId())
                            .contentType("application/json")
                            .content(json.writeValueAsString(mcpCall)))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertNoPrivateFields(mcpBody);
        }
    }

    @Test
    void workerReceives403BeforeClarificationForOwnerOnlyToolsWithoutExecutingReportsOrFinance() throws Exception {
        Actor owner = registerOwner();
        Actor worker = addWorker(owner.farmId());
        Actor foreignOwner = registerOwner();
        String workerConversation = createConversation(worker);
        String ownerConversation = createConversation(owner);

        for (String lang : java.util.List.of("vi", "en")) {
            for (String prompt : java.util.List.of("profit-missing-date", "feeding-report-missing-date")) {
                mvc.perform(post("/agent/conversations/" + workerConversation + "/messages")
                                .header("Idempotency-Key", AgentRetryTestFixtures.key())
                                .header("Accept-Language", lang)
                                .with(uniqueIp())
                                .header("Authorization", "Bearer " + worker.token())
                                .header("X-Farm-Id", worker.farmId())
                                .contentType("application/json")
                                .content(json.writeValueAsString(Map.of("content", prompt))))
                        .andExpect(status().isForbidden());
            }
        }
        mvc.perform(post("/test/a01/mcp-read")
                        .header("Authorization", "Bearer " + worker.token())
                        .header("X-Farm-Id", worker.farmId())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of(
                                "name", "feeding.report",
                                "arguments", Map.of("from", "invalid-date")))))
                .andExpect(status().isForbidden());
        verifyNoInteractions(financialSummary, feedingReport);

        mvc.perform(post("/agent/conversations/" + ownerConversation + "/messages")
                        .header("Idempotency-Key", AgentRetryTestFixtures.key())
                        .header("Accept-Language", "vi")
                        .with(uniqueIp())
                        .header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("content", "profit-missing-date"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.kind").value("CLARIFICATION"))
                .andExpect(jsonPath("$.data.toolName").value("finance.summary"));

        // Demoting an owner revokes Owner-only access; foreign-farm access returns 403/404 without data leak.
        jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=? AND user_id=?",
                owner.farmId(), owner.userId());
        entityManager.clear();
        mvc.perform(post("/agent/conversations/" + ownerConversation + "/messages")
                        .header("Idempotency-Key", AgentRetryTestFixtures.key())
                        .with(uniqueIp())
                        .header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("content", "profit-missing-date"))))
                .andExpect(status().isForbidden());
        mvc.perform(post("/agent/conversations/" + ownerConversation + "/messages")
                        .header("Idempotency-Key", AgentRetryTestFixtures.key())
                        .with(uniqueIp())
                        .header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", foreignOwner.farmId())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("content", "profit-missing-date"))))
                .andExpect(status().isForbidden());
    }

    private static void assertNoPrivateFields(String body) {
        assertThat(body).doesNotContain(
                "purchasePrice",
                "12345678",
                "PRIVATE_NOTE",
                "PRIVATE_SUPPLIER");
    }
}
