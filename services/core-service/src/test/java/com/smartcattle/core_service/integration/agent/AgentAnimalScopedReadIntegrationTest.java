package com.smartcattle.core_service.integration.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.GeneratedAdvice;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.VerifiedToken;
import com.smartcattle.core_service.integration.mcp.McpAccessProperties;
import com.smartcattle.core_service.integration.mcp.McpToolAdapter;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

class AgentAnimalScopedReadIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final ObjectMapper LEGACY_MAPPER = new ObjectMapper();
    private static Path keyFile;

    @Autowired PlatformTransactionManager transactions;
    @Autowired McpToolAdapter adapter;
    @Autowired EntityManagerFactory entityManagerFactory;
    @MockitoBean McpAccessProperties access;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) throws Exception {
        SCHEMA.bind(properties);
        properties.add("spring.jpa.properties.hibernate.generate_statistics", () -> true);
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        keyFile = Files.createTempFile("mcp-animal-read-test-", ".pem");
        Files.writeString(keyFile, "-----BEGIN PRIVATE KEY-----\n" + Base64.getEncoder()
                .encodeToString(generator.generateKeyPair().getPrivate().getEncoded()) + "\n-----END PRIVATE KEY-----\n");
        properties.add("app.mcp.enabled", () -> true);
        properties.add("app.mcp.oauth.issuer", () -> "https://core.example.test");
        properties.add("app.mcp.oauth.resource", () -> "https://core.example.test/mcp");
        properties.add("app.mcp.oauth.signing-key-file", keyFile::toString);
        properties.add("app.mcp.oauth.key-id", () -> "animal-read-fixture-key");
        properties.add("app.mcp.oauth.clients[0].id", () -> "animal-read-fixture");
        properties.add("app.mcp.oauth.clients[0].name", () -> "Animal read fixture");
        properties.add("app.mcp.oauth.clients[0].redirect-uris[0]", () -> "https://client.example.test/callback");
        properties.add("app.mcp.oauth.clients[0].scopes[0]", () -> "mcp.read");
    }

    @AfterAll
    static void cleanup(@Autowired JdbcTemplate jdbc) throws Exception {
        SCHEMA.drop(jdbc);
        if (keyFile != null) Files.deleteIfExists(keyFile);
    }

    @Test
    void animalReadsResolveCodeAndUuidEnforceTenantAndRejectAmbiguityOrConflictsAcrossAgentAndMcp() throws Exception {
        UUID activeId = cattle(actor, "SC-001", "ACTIVE", null);
        UUID soldId = cattle(actor, "SD-008", "SOLD", null);
        UUID exitedId = cattle(actor, "EX-009", "EXITED", null);
        cattle(actor, "DEL-007", "ACTIVE", Instant.now());
        cattle(actor, "AMB-1", "ACTIVE", null);
        cattle(actor, "amb-1", "ACTIVE", null);

        Actor foreign = owner();
        cattle(foreign, "FOREIGN-1", "ACTIVE", null);

        growth(actor, activeId, LocalDateTime.of(2026, 2, 5, 8, 0), new BigDecimal("250.50"));
        growth(actor, exitedId, LocalDateTime.of(2026, 2, 6, 8, 0), new BigDecimal("310.00"));
        vaccination(actor, activeId, LocalDateTime.of(2026, 2, 5, 9, 0), "LumpyVax", "ACTIVE");
        vaccination(actor, soldId, LocalDateTime.of(2026, 2, 6, 9, 0), "SoldVax", "ACTIVE");

        doReturn(new GeneratedAdvice(List.of("Grounded summary."), List.of(), List.of()))
                .when(generator).generate(any());

        for (String tool : List.of("cattle.get", "cattle.growth", "cattle.history", "vaccination.record.list")) {
            when(planner.plan(anyString(), anyList())).thenReturn(new AgentIntent(
                    ReplyKind.READ, tool, null, null, null, null, null, null, "SC-001"));
            JsonNode byCode = message(key(), tool + " SC-001", 201).at("/data");
            assertThat(byCode.path("toolName").asString()).isEqualTo(tool);

            when(planner.plan(anyString(), anyList())).thenReturn(new AgentIntent(
                    ReplyKind.READ, tool, activeId.toString(), null, null, null, null, null, null));
            JsonNode byUuid = message(key(), tool + " uuid", 201).at("/data");
            assertThat(byUuid.path("toolName").asString()).isEqualTo(tool);
        }

        when(planner.plan(anyString(), anyList())).thenReturn(new AgentIntent(
                ReplyKind.READ, "growth.report", null, null, "2026-02-01", "2026-03-01", null, null, "SC-001"));
        JsonNode growthReport = message(key(), "growth report SC-001", 201).at("/data");
        assertThat(growthReport.at("/data/measurements/items").size()).isEqualTo(1);
        assertThat(growthReport.at("/data/measurements/items/0/cattleId").asString()).isEqualTo(activeId.toString());

        when(planner.plan(anyString(), anyList())).thenReturn(new AgentIntent(
                ReplyKind.ADVICE, "cattle.get", null, null, null, null, null, null, "EX-009"));
        message(key(), "advice EX-009", 201);
        verify(generator).generate(argThat(req -> req.grounding().sources().stream()
                .anyMatch(s -> s.resourceId().equals(exitedId))));

        for (String badCode : List.of("FOREIGN-1", "UNKNOWN-99", "DEL-007")) {
            when(planner.plan(anyString(), anyList())).thenReturn(new AgentIntent(
                    ReplyKind.READ, "cattle.get", null, null, null, null, null, null, badCode));
            message(key(), "bad " + badCode, 404);
        }

        when(planner.plan(anyString(), anyList())).thenReturn(new AgentIntent(
                ReplyKind.READ, "cattle.get", null, null, null, null, null, null, "Amb-1"));
        message(key(), "ambiguous", 409);

        when(planner.plan(anyString(), anyList())).thenReturn(new AgentIntent(
                ReplyKind.READ, "cattle.get", null, null, null, null, null, null, "SD-008"));
        assertThat(message(key(), "sold history", 201).at("/data/data/status").asString()).isEqualTo("SOLD");

        // MCP read path exercises the shared schema, input policy, dispatcher and resolver.
        McpTransportContext mcpContext = mcpReadContext();
        var specs = adapter.specifications(new JacksonMcpJsonMapper(json));
        var cattleGetSpec = specs.stream().filter(s -> s.tool().name().equals("cattle_get")).findFirst().orElseThrow();
        JsonNode mcpSchema = json.valueToTree(cattleGetSpec.tool().inputSchema());
        assertThat(mcpSchema.at("/properties").has("cattleCode")).isTrue();
        assertThat(mcpSchema.at("/properties").has("resourceId")).isTrue();
        assertThat(mcpSchema.at("/required").size()).isZero();

        CallToolResult mcpOk = cattleGetSpec.callHandler().apply(mcpContext,
                CallToolRequest.builder("cattle_get").arguments(Map.of("cattleCode", "SC-001")).build());
        assertThat(mcpOk.isError()).isFalse();
        assertThat(json.valueToTree(mcpOk.structuredContent()).at("/data/id").asString()).isEqualTo(activeId.toString());

        CallToolResult mcpConflictBoth = cattleGetSpec.callHandler().apply(mcpContext,
                CallToolRequest.builder("cattle_get").arguments(Map.of("resourceId", activeId.toString(), "cattleCode", "SC-001")).build());
        assertThat(mcpConflictBoth.isError()).isTrue();

        CallToolResult mcpAmbiguous = cattleGetSpec.callHandler().apply(mcpContext,
                CallToolRequest.builder("cattle_get").arguments(Map.of("cattleCode", "Amb-1")).build());
        assertThat(mcpAmbiguous.isError()).isTrue();

        CallToolResult mcpDeleted = cattleGetSpec.callHandler().apply(mcpContext,
                CallToolRequest.builder("cattle_get").arguments(Map.of("cattleCode", "DEL-007")).build());
        assertThat(mcpDeleted.isError()).isTrue();

        CallToolResult mcpForeign = cattleGetSpec.callHandler().apply(mcpContext,
                CallToolRequest.builder("cattle_get").arguments(Map.of("cattleCode", "FOREIGN-1")).build());
        assertThat(mcpForeign.isError()).isTrue();
    }

    @Test
    void aGreetingOrHelpRequestNeedsNoModel() throws Exception {
        for (String prompt : new String[]{"Hi", "Xin chào!", "Bạn làm được gì?"}) {
            var result = message(key(), prompt, 201).path("data");
            assertThat(result.path("kind").asText()).isEqualTo("CLARIFICATION");
            assertThat(result.path("toolName").asText()).isEqualTo("assistant.help");
            assertThat(result.path("content").asText()).containsAnyOf("Chào bạn!", "Hello!");
            assertThat(result.hasNonNull("data")).isFalse();
        }
        verifyNoInteractions(planner);
    }

    @Test
    void anAssignableMemberLookupDoesNotInferAvailabilityOrCallThePlanner() throws Exception {
        var result = message(key(), "Ai có thể được giao việc?", 201).path("data");
        assertThat(result.path("kind").asText()).isEqualTo("READ");
        assertThat(result.path("toolName").asText()).isEqualTo("work.assignee.list");
        assertThat(result.path("data").path("items").isArray()).isTrue();
        assertThat(result.toString()).doesNotContain("availabilityVerified", "email", "phone");
        verifyNoInteractions(planner);
    }

    @Test
    void intakeWeightIsNotANewWeighIn() throws Exception {
        cattle(actor, "GROW-13", "ACTIVE", null);
        when(planner.plan(anyString(), anyList())).thenReturn(new AgentIntent(
                ReplyKind.READ, "cattle.growth", null, null, null, null, null, null, "GROW-13"));
        var result = message(key(), "latest weight GROW-13", 201).path("data");
        assertThat(result.path("answered").asBoolean()).isTrue();
        assertThat(result.path("content").asText()).contains("100", "kg").containsAnyOf("lúc nhập", "at intake")
                .containsAnyOf("Chưa có lần cân", "No subsequent weigh");
    }

    @Test
    void cattleGrowthAgentReturnsLatestDescWhileRestGrowthRemainsAscAndQueriesStayBounded() throws Exception {
        UUID cattleId = cattle(actor, "GROW-12", "ACTIVE", null);
        for (int i = 0; i < 12; i++) {
            growth(actor, cattleId, LocalDateTime.of(2026, 1, 1 + i, 8, 0), new BigDecimal(201 + i));
        }

        JsonNode rest = call(as(get("/cattle/{id}/growth-records?page=0&size=10", cattleId), actor), null, 200).path("data");
        assertThat(rest.path("items").size()).isEqualTo(10);
        assertThat(rest.at("/page/totalElements").asLong()).isEqualTo(12);
        assertThat(rest.at("/items/0/weightKg").decimalValue()).isEqualByComparingTo("201");
        assertThat(rest.at("/items/9/weightKg").decimalValue()).isEqualByComparingTo("210");

        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.clear();

        when(planner.plan(anyString(), anyList())).thenReturn(new AgentIntent(
                ReplyKind.READ, "cattle.growth", null, null, null, null, null, null, "GROW-12"));
        JsonNode agent = message(key(), "latest growth GROW-12", 201).at("/data/data");
        assertThat(agent.path("items").size()).isEqualTo(10);
        assertThat(agent.at("/page/totalElements").asLong()).isEqualTo(12);
        assertThat(agent.at("/items/0/weightKg").decimalValue()).isEqualByComparingTo("212");
        assertThat(agent.at("/items/9/weightKg").decimalValue()).isEqualByComparingTo("203");
        assertThat(stats.getPrepareStatementCount()).isLessThanOrEqualTo(10);
    }

    @Test
    void vaccinationListFiltersAnimalExcludesVoidedAndDeletedAndSortsDescBeforePagination() throws Exception {
        UUID targetId = cattle(actor, "VAC-01", "ACTIVE", null);
        UUID otherId = cattle(actor, "VAC-02", "ACTIVE", null);
        UUID deletedId = cattle(actor, "VAC-DEL", "ACTIVE", Instant.now());

        LocalDateTime tied = LocalDateTime.of(2026, 2, 5, 10, 0);
        UUID tiedLow = UUID.fromString("00000000-0000-0000-0000-000000000010");
        UUID tiedHigh = UUID.fromString("00000000-0000-0000-0000-000000000020");
        vaccinationWithId(actor, tiedLow, targetId, tied, "TiedLow", "ACTIVE");
        vaccinationWithId(actor, tiedHigh, targetId, tied, "TiedHigh", "ACTIVE");
        for (int i = 0; i < 10; i++) {
            vaccination(actor, targetId, LocalDateTime.of(2026, 1, 1 + i, 8, 0), "Target-" + i, "ACTIVE");
        }
        UUID newestOtherId = null;
        for (int i = 0; i < 3; i++) {
            vaccination(actor, targetId, LocalDateTime.of(2026, 3, 1 + i, 8, 0), "Voided-" + i, "VOIDED");
            newestOtherId = vaccination(actor, otherId, LocalDateTime.of(2026, 2, 10 + i, 8, 0), "Other-" + i, "ACTIVE");
        }
        vaccination(actor, deletedId, LocalDateTime.of(2026, 2, 20, 8, 0), "Deleted-0", "ACTIVE");
        vaccination(actor, deletedId, LocalDateTime.of(2026, 2, 21, 8, 0), "Deleted-1", "ACTIVE");

        when(planner.plan(anyString(), anyList())).thenReturn(new AgentIntent(
                ReplyKind.READ, "vaccination.record.list", null, null, null, null, null, null, "VAC-01"));
        JsonNode filtered = message(key(), "vac VAC-01", 201).at("/data/data");
        assertThat(filtered.path("items").size()).isEqualTo(10);
        assertThat(filtered.at("/page/totalElements").asLong()).isEqualTo(12);
        assertThat(filtered.at("/items/0/id").asString()).isEqualTo(tiedHigh.toString());
        assertThat(filtered.at("/items/1/id").asString()).isEqualTo(tiedLow.toString());
        assertThat(filtered.toString()).doesNotContain("Voided-", "Other-", "Deleted-");

        when(planner.plan(anyString(), anyList())).thenReturn(new AgentIntent(
                ReplyKind.READ, "vaccination.record.list", null, null, null, null, null, null, null));
        JsonNode farmWide = message(key(), "vac all", 201).at("/data/data");
        assertThat(farmWide.path("items").size()).isEqualTo(10);
        assertThat(farmWide.at("/page/totalElements").asLong()).isEqualTo(15);
        assertThat(farmWide.at("/items/0/id").asString()).isEqualTo(newestOtherId.toString());
        assertThat(farmWide.toString()).doesNotContain("Voided-", "Deleted-");
    }

    @Test
    void terminalAnimalHistoryRemainsReadableWhileActionDraftsStayBlocked() throws Exception {
        UUID soldId = cattle(actor, "TERM-SOLD", "SOLD", null);
        growth(actor, soldId, LocalDateTime.of(2026, 2, 1, 8, 0), new BigDecimal("290.00"));

        when(planner.plan(anyString(), anyList())).thenReturn(new AgentIntent(
                ReplyKind.READ, "cattle.history", null, null, null, null, null, null, "TERM-SOLD"));
        JsonNode history = message(key(), "history TERM-SOLD", 201).at("/data");
        assertThat(history.path("toolName").asString()).isEqualTo("cattle.history");

        Map<String, Object> candidate = new LinkedHashMap<>();
        candidate.put("cattleId", soldId.toString());
        candidate.put("measuredAt", "2026-02-10T09:00:00");
        candidate.put("weightKg", 295);
        when(drafts.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "growth_record.create", LEGACY_MAPPER.valueToTree(candidate)));

        draft(key(), "Ghi nhận cân bò " + soldId + " lúc 2026-02-10 09:00 khối lượng 295 kg", 409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE conversation_id=?",
                Integer.class, conversation)).isZero();
    }

    private McpTransportContext mcpReadContext() {
        when(access.allowedFarms()).thenReturn(Set.of(actor.farm()));
        UUID grant = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO mcp_grants(id,user_id,farm_id,client_id,scopes,user_token_version,created_at,expires_at)
                VALUES (?,?,?,'animal-read-fixture','mcp.read',0,now(),now()+interval '1 day')
                """, grant, actor.user(), actor.farm());
        return McpTransportContext.create(Map.of(
                McpToolAdapter.BINDING, new VerifiedToken(grant, actor.user(), "animal-read-fixture", Set.of("mcp.read"), 0),
                McpToolAdapter.REQUEST, new ServletRequestAttributes(new MockHttpServletRequest())));
    }

    private UUID cattle(Actor who, String code, String status, Instant deletedAt) {
        UUID id = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("""
                    INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date,status,deleted_at)
                    VALUES (?,?,?,'Brahman','MALE','2024-01-01',?,?)
                    """, id, who.farm(), code, status, deletedAt == null ? null : Timestamp.from(deletedAt));
            jdbc.update("""
                    INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,
                        initial_weight_kg,initial_health_status,created_by)
                    VALUES (?,?,?,'Test intake','2024-01-01',0,100,'Healthy',?)
                    """, UUID.randomUUID(), who.farm(), id, who.user());
        });
        return id;
    }

    private void growth(Actor who, UUID cattleId, LocalDateTime at, BigDecimal weight) {
        jdbc.update("""
                INSERT INTO growth_records(id,farm_id,cattle_id,measured_at,weight_kg,note,created_by)
                VALUES (?,?,?,?,?,'PRIVATE_NOTE',?)
                """, UUID.randomUUID(), who.farm(), cattleId, at, weight, who.user());
    }

    private UUID vaccination(Actor who, UUID cattleId, LocalDateTime at, String name, String status) {
        UUID id = UUID.randomUUID();
        vaccinationWithId(who, id, cattleId, at, name, status);
        return id;
    }

    private void vaccinationWithId(Actor who, UUID id, UUID cattleId, LocalDateTime at, String name, String status) {
        jdbc.update("""
                INSERT INTO vaccination_records(id,farm_id,cattle_id,vaccine_name,dosage,vaccinated_at,record_status,created_by)
                VALUES (?,?,?,?,'1 dose',?,?,?)
                """, id, who.farm(), cattleId, name, at, status, who.user());
    }
}
