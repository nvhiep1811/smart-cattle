package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase.Worker;

import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.VerifiedToken;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolCatalog;
import com.smartcattle.core_service.integration.mcp.McpAccessProperties;
import com.smartcattle.core_service.integration.mcp.McpToolAdapter;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** MCP ON / Agent actions OFF: no quota, provider or Owner execution permission is borrowed for proposal creation. */
@SpringBootTest(properties = {"app.subscription.entitlements.mode=ENFORCE", "APP_AGENT_ACTIONS_ENABLED=false",
        "app.proposals.delegated.creation-enabled=true", "app.proposals.delegated.decisions-enabled=true"})
class McpDelegatedProposalIntegrationTest extends DelegatedProposalTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final String CLIENT = "delegated-fixture";
    private static Path key;
    @DynamicPropertySource static void configure(DynamicPropertyRegistry properties) throws Exception {
        SCHEMA.bind(properties);
        var generator = KeyPairGenerator.getInstance("RSA"); generator.initialize(2048); key = Files.createTempFile("mcp-delegated-fixture-", ".pem");
        Files.writeString(key, "-----BEGIN PRIVATE KEY-----\n" + Base64.getEncoder().encodeToString(generator.generateKeyPair().getPrivate().getEncoded()) + "\n-----END PRIVATE KEY-----\n");
        properties.add("app.mcp.enabled", () -> true); properties.add("app.mcp.proposals.write-enabled", () -> true);
        properties.add("app.mcp.proposals.approval-enabled", () -> true);
        properties.add("app.mcp.proposals.approval-base-url", () -> "https://core.example.test/api/v1/approvals/mcp");
        properties.add("app.mcp.oauth.issuer", () -> "https://core.example.test/api/v1");
        properties.add("app.mcp.oauth.resource", () -> "https://core.example.test/api/v1/mcp");
        properties.add("app.mcp.oauth.signing-key-file", key::toString); properties.add("app.mcp.oauth.key-id", () -> "delegated-fixture-key");
        properties.add("app.mcp.oauth.clients[0].id", () -> CLIENT); properties.add("app.mcp.oauth.clients[0].name", () -> "Delegated fixture");
        properties.add("app.mcp.oauth.clients[0].redirect-uris[0]", () -> "https://client.example.test/callback");
        properties.add("app.mcp.oauth.clients[0].scopes[0]", () -> "mcp.read"); properties.add("app.mcp.oauth.clients[0].scopes[1]", () -> "mcp.propose");
    }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) throws Exception { SCHEMA.drop(jdbc); if (key != null) Files.deleteIfExists(key); }
    @Autowired McpToolAdapter adapter;
    @Autowired BusinessToolCatalog catalog;
    @Autowired TenantContext selected;
    @Autowired PlatformTransactionManager lifecycleTransactions;
    @MockitoBean McpAccessProperties access;
    Worker worker; UUID target, grant;
    @BeforeEach void fixtures() throws Exception {
        when(access.allowedFarms()).thenReturn(Set.of(actor.farm())); when(access.grantTtl()).thenReturn(Duration.ofDays(1));
        worker = worker(); target = cattle(); grant = grant(worker.actor().user());
    }
    private UUID grant(UUID user) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO mcp_grants(id,user_id,farm_id,client_id,scopes,user_token_version,created_at,expires_at)
                VALUES (?,?,?,?,'mcp.propose mcp.read',0,now(),now()+interval '1 day')
                """, id, user, actor.farm(), CLIENT);
        return id;
    }
    private McpTransportContext context(UUID grant, UUID user) {
        return McpTransportContext.create(Map.of(McpToolAdapter.BINDING, new VerifiedToken(grant, user, CLIENT, Set.of("mcp.read", "mcp.propose"), 0),
                McpToolAdapter.REQUEST, new ServletRequestAttributes(new MockHttpServletRequest())));
    }
    private JsonNode tool(McpTransportContext context, String name, Map<String, Object> arguments, boolean error) {
        var spec = adapter.specifications(new JacksonMcpJsonMapper(json)).stream().filter(item -> item.tool().name().equals(name)).findFirst().orElseThrow();
        var result = spec.callHandler().apply(context, toolRequest(name, arguments));
        assertThat(Boolean.TRUE.equals(result.isError())).as("Tool result %s", result.structuredContent()).isEqualTo(error);
        return json.valueToTree(result.structuredContent());
    }
    private Map<String, Object> care() {
        return Map.of("cattleId", target.toString(), "taskContent", "MCP worker request", "priority", "NORMAL", "durationMinutes", 30,
                "scheduledAt", LocalDateTime.now().plusDays(5).withNano(0).toString());
    }

    @Test void readOnlyFarmCannotSubmitNewMcpOwnerDelegatedProposal() {
        new TransactionTemplate(lifecycleTransactions).executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            jdbc.update("""
                    UPDATE onboarding_policy_cutovers SET phase='ACTIVE',cutoff_at=CURRENT_TIMESTAMP,manifest_sha256=?,
                        captured_farm_count=0,activated_at=CURRENT_TIMESTAMP WHERE singleton
                    """, "b".repeat(64));
            var denied = tool(context(grant, worker.actor().user()), "care_schedule_propose_create",
                    Map.of("idempotencyKey", UUID.randomUUID().toString(), "approvalMode", "OWNER", "arguments", care()), true);
            assertThat(denied.path("code").asString()).isEqualTo("SUBSCRIPTION_REQUIRED");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM business_proposal_delegations WHERE farm_id=?", Integer.class, actor.farm())).isZero();
            verifyNoInteractions(planner, drafts, generator);
        });
    }
    @Test void workerSeesOnlyApprovedPlanningToolsWithoutPrivateReadsOrAnyApprovalTool() {
        var visible = adapter.visible(context(grant, worker.actor().user()));
        assertThat(visible).contains("care_schedule_propose_create", "feeding_schedule_propose_create", "vaccination_schedule_propose_create",
                "work_task_propose_create", "sale_plan_propose_create", "care_record_propose_create", "feeding_log_propose_create", "vaccination_record_propose_create", "proposal_get_status");
        assertThat(visible).doesNotContain("herd_report", "feeding_report", "health_report", "proposal_confirm", "proposal_execute", "proposal_approve");
        var definition = catalog.writeDefinitions().stream().filter(d -> d.name().equals("care_schedule.propose_create")).findFirst().orElseThrow();
        assertThat(definition.ownerOnly()).isTrue();
        assertThat(json.readTree(definition.inputSchema()).at("/properties/approvalMode/enum")).isEqualTo(json.readTree("[\"SELF\",\"OWNER\"]"));
    }
    @Test void ownerModeCreatesOnlyOnePendingProposalAndKeepsItsOriginalGrantOnReplay() throws Exception {
        var context = context(grant, worker.actor().user()); String key = UUID.randomUUID().toString();
        var body = Map.<String, Object>of("idempotencyKey", key, "approvalMode", "OWNER", "arguments", care());
        var first = tool(context, "care_schedule_propose_create", body, false);
        var replay = tool(context, "care_schedule_propose_create", body, false);
        assertThat(replay.path("proposalId")).isEqualTo(first.path("proposalId"));
        assertThat(first.path("approvalUrl").asString()).isEqualTo("https://core.example.test/api/v1/approvals/delegated/" + first.path("proposalId").asString());
        var status = tool(context, "proposal_get_status", Map.of("proposalId", first.path("proposalId").asString()), false);
        assertThat(status.toString()).doesNotContain("9000000", "purchasePrice", "proposedChanges", worker.conversation().toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT mcp_grant_id FROM agent_action_proposals WHERE id=?::uuid", UUID.class, first.path("proposalId").asString())).isEqualTo(grant);
        jdbc.update("UPDATE mcp_grants SET revoked_at=now() WHERE id=?", grant);
        tool(context(grant(worker.actor().user()), worker.actor().user()), "care_schedule_propose_create", body, true);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM business_proposal_delegations WHERE farm_id=?", Integer.class, actor.farm())).isEqualTo(1);
        assertThat(call(as(get("/farms/{farm}/delegated-proposals", actor.farm()), actor), null, 200).at("/data/page/totalElements").asInt()).isZero();
        verifyNoInteractions(planner, drafts, generator); assertThat(counter("used")).isZero();
    }
    @Test void anotherLiveGrantCannotReplayOrRebindAnExistingOwnerRequest() {
        String key = UUID.randomUUID().toString(); var body = Map.<String, Object>of("idempotencyKey", key, "approvalMode", "OWNER", "arguments", care());
        var first = tool(context(grant, worker.actor().user()), "care_schedule_propose_create", body, false);
        var denied = tool(context(grant(worker.actor().user()), worker.actor().user()), "care_schedule_propose_create", body, true);
        assertThat(denied.path("code").asString()).isEqualTo("CONFLICT");
        assertThat(jdbc.queryForObject("SELECT mcp_grant_id FROM agent_action_proposals WHERE id=?::uuid", UUID.class, first.path("proposalId").asString())).isEqualTo(grant);
    }
    @Test void scopedToolRestoresTheExistingRequestTenantAndSecurityOnSuccessAndFailure() {
        UUID previousFarm = UUID.randomUUID(), previousMembership = UUID.randomUUID();
        selected.select(previousFarm, previousMembership, FarmRole.FARM_OWNER);
        var previousSecurity = SecurityContextHolder.getContext();
        var request = RequestContextHolder.currentRequestAttributes();
        var context = McpTransportContext.create(Map.of(McpToolAdapter.BINDING,
                new VerifiedToken(grant, worker.actor().user(), CLIENT, Set.of("mcp.read", "mcp.propose"), 0), McpToolAdapter.REQUEST, request));
        tool(context, "care_schedule_propose_create", Map.of("idempotencyKey", UUID.randomUUID().toString(), "approvalMode", "OWNER", "arguments", care()), false);
        assertThat(selected.getFarmId()).isEqualTo(previousFarm); assertThat(selected.getMembershipId()).isEqualTo(previousMembership);
        assertThat(selected.getRole()).isEqualTo(FarmRole.FARM_OWNER); assertThat(SecurityContextHolder.getContext()).isSameAs(previousSecurity);
        tool(context, "care_schedule_propose_create", Map.of("idempotencyKey", UUID.randomUUID().toString(), "approvalMode", "invalid", "arguments", care()), true);
        assertThat(selected.getFarmId()).isEqualTo(previousFarm); assertThat(selected.getMembershipId()).isEqualTo(previousMembership);
        assertThat(RequestContextHolder.getRequestAttributes()).isSameAs(request); assertThat(SecurityContextHolder.getContext()).isSameAs(previousSecurity);
    }
    @Test void readOnlyBearerCannotReadDelegatedStatusThroughAProposeScopedTool() {
        var first = tool(context(grant, worker.actor().user()), "care_schedule_propose_create",
                Map.of("idempotencyKey", UUID.randomUUID().toString(), "approvalMode", "OWNER", "arguments", care()), false);
        var readOnly = McpTransportContext.create(Map.of(McpToolAdapter.BINDING,
                new VerifiedToken(grant, worker.actor().user(), CLIENT, Set.of("mcp.read"), 0),
                McpToolAdapter.REQUEST, new ServletRequestAttributes(new MockHttpServletRequest())));
        var denied = tool(readOnly, "proposal_get_status", Map.of("proposalId", first.path("proposalId").asString()), true);
        assertThat(denied.path("code").asString()).isEqualTo("FORBIDDEN");
    }
    @Test void reportedActualMetadataIsVisibleToTheMcpRequesterWithoutExposingPersonnelOrPayload() {
        var context = context(grant, worker.actor().user());
        var first = tool(context, "care_record_propose_create", Map.of("idempotencyKey", UUID.randomUUID().toString(), "approvalMode", "OWNER",
                "arguments", Map.of("cattleId", target.toString(), "performedAt", LocalDateTime.now().minusHours(1).withNano(0).toString(),
                        "content", "Reported fixture", "result", "Observation only")), false);
        for (var response : new JsonNode[]{first, tool(context, "proposal_get_status", Map.of("proposalId", first.path("proposalId").asString()), false)}) {
            assertThat(response.path("approvalMode").asString()).isEqualTo("OWNER");
            assertThat(response.path("reportedActualNotPhysicallyVerified").asBoolean()).isTrue();
            assertThat(response.toString()).doesNotContain("requesterId", "recorderId", "submittedChanges", "Observation only", "grantId");
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_records WHERE farm_id=?", Integer.class, actor.farm())).isZero();
    }
    @Test void selfAndOwnerModesCannotReuseOneMcpKeyAndOwnerCannotDelegateToSelf() {
        var context = context(grant, worker.actor().user()); String key = UUID.randomUUID().toString();
        var actual = Map.of("cattleId", target.toString(), "performedAt", LocalDateTime.now().minusHours(1).withNano(0).toString(), "content", "Fixture", "result", "Fixture observation");
        // Workers cannot write records directly (SELF mode is owner-only); they can only ask the owner to review.
        assertThat(tool(context, "care_record_propose_create", Map.of("idempotencyKey", key, "arguments", actual), true)
                .path("code").asString()).isEqualTo("FORBIDDEN");
        assertThat(tool(context, "care_record_propose_create", Map.of("idempotencyKey", key, "approvalMode", "SELF", "arguments", actual), true)
                .path("code").asString()).isEqualTo("FORBIDDEN");
        var delegated = tool(context, "care_record_propose_create", Map.of("idempotencyKey", key, "approvalMode", "OWNER", "arguments", actual), false);
        var replay = tool(context, "care_record_propose_create", Map.of("idempotencyKey", key, "approvalMode", "OWNER", "arguments", actual), false);
        assertThat(replay.path("proposalId")).isEqualTo(delegated.path("proposalId"));
        tool(context(grant(actor.user()), actor.user()), "care_schedule_propose_create", Map.of("idempotencyKey", UUID.randomUUID().toString(), "approvalMode", "OWNER", "arguments", care()), true);
        tool(context, "care_schedule_propose_create", Map.of("idempotencyKey", UUID.randomUUID().toString(), "approvalMode", "self", "arguments", care()), true);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_records WHERE farm_id=?", Integer.class, actor.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isZero();
    }

    private static CallToolRequest toolRequest(String name, Map<String, Object> arguments) {
        return CallToolRequest.builder(name).arguments(arguments).build();
    }}
