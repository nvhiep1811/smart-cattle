package com.smartcattle.core_service.testsupport.ai;

import com.smartcattle.core_service.testsupport.database.DedicatedTestDatabase;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;

import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftPlanner;
import com.smartcattle.core_service.domain.agent.planning.AgentDraftPromptContext;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.agent.planning.AgentIntentPlanner;
import com.smartcattle.core_service.domain.agent.planning.AgentAdviceGenerator;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.gateway.AiInvocationContext;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.AdviceRequest;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.entitlement.LegacyEntitlementReviewService;
import com.smartcattle.core_service.domain.subscription.entitlement.LegacyEntitlementReviewRepository;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** All fixture writes commit; only the two external planner ports are replaced. */
@SpringBootTest(properties = {"app.subscription.entitlements.mode=ENFORCE", "APP_AGENT_ACTIONS_ENABLED=true"})
@AutoConfigureMockMvc
@Import(AiMeteredAgentHttpTestDatabase.Readiness.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public abstract class AiMeteredAgentHttpTestDatabase {
    @Autowired protected MockMvc mvc;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected JsonMapper json;
    @MockitoBean protected AgentIntentPlanner planner;
    @MockitoBean protected AgentAdviceGenerator generator;
    @MockitoBean protected AgentActionDraftPlanner drafts;
    protected Actor actor;
    protected UUID conversation;

    public record Actor(UUID user, UUID farm, String bearer) {}

    @TestConfiguration(proxyBeanMethods = false)
    public static class Readiness {
        @Bean FlywayMigrationStrategy ownedMeteredReadiness() {
            return flyway -> {
                DedicatedTestDatabase.requireConfiguredTarget();
                assertThat(flyway.getConfiguration().getDefaultSchema()).matches("agent_quota_it_[a-f0-9]{32}");
                flyway.migrate();
                JdbcTemplate fixtureJdbc = new JdbcTemplate(flyway.getConfiguration().getDataSource());
                fixtureJdbc.queryForList("SELECT id FROM service_plans WHERE is_default OR (status='ACTIVE' AND price>0)", UUID.class)
                        .forEach(plan -> EntitlementTestFixtures.configure(fixtureJdbc, plan));
                new LegacyEntitlementReviewService(new LegacyEntitlementReviewRepository(fixtureJdbc), new EntitlementPolicyCodec()).review();
            };
        }
    }

    @BeforeEach protected void committedFixtures() throws Exception {
        when(generator.generate(any())).thenThrow(new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE, AiFailureEvidence.NO_DISPATCH));
        policy(31, true);
        when(planner.plan(anyString(), anyList())).thenReturn(advice());
        when(drafts.plan(anyString())).thenReturn(new AgentActionDraftChoice.NoAction(
                AgentActionDraftChoice.Reason.MISSING_DETAILS, AgentActionDraftChoice.MissingField.MULTIPLE));
        when(planner.plan(any(AiInvocationContext.class), anyString(), anyList()))
                .thenAnswer(call -> planner.plan(call.getArgument(1, String.class), call.getArgument(2)));
        when(drafts.plan(any(AiInvocationContext.class), anyString()))
                .thenAnswer(call -> drafts.plan(call.getArgument(1, String.class)));
        when(drafts.plan(any(AiInvocationContext.class), anyString(), any(AgentDraftPromptContext.class)))
                .thenAnswer(call -> drafts.plan(
                        call.getArgument(0, AiInvocationContext.class),
                        call.getArgument(1, String.class)));
        when(generator.generate(any(AiInvocationContext.class), any(AdviceRequest.class)))
                .thenAnswer(call -> generator.generate(call.getArgument(1, AdviceRequest.class)));
        actor = owner();
        conversation = createConversationFixture();
    }

    /** Current-schema tests exercise HTTP; migration fixtures override using their historical projection. */
    protected UUID createConversationFixture() throws Exception {
        return UUID.fromString(call(as(post("/agent/conversations"), actor), null, 201).path("data").path("id").asString());
    }

    protected Actor owner() throws Exception {
        String name = "metered_" + UUID.randomUUID().toString().replace("-", "");
        JsonNode account = call(post("/test/farms").with(request -> { request.setRemoteAddr(name); return request; }),
                Map.of("username", name, "email", name + "@example.test", "password", "StrongPass!123", "farmName", name), 201).path("data");
        return new Actor(UUID.fromString(account.at("/user/id").asString()),
                UUID.fromString(account.at("/user/memberships/0/farmId").asString()), "Bearer " + account.path("token").asString());
    }

    protected void policy(long allowance, boolean enabled) {
        String capabilities = enabled ? "[\"AI_AGENT\",\"AI_VISION\"]" : "[]";
        jdbc.update("UPDATE service_plans SET entitlement_policy=?::jsonb,entitlement_policy_revision=entitlement_policy_revision+1 WHERE is_default",
                "{\"schemaVersion\":2,\"capabilities\":" + capabilities + ",\"limits\":{\"activeCattle\":50,\"workerSeats\":10,\"aiAgentMonthly\":"
                        + allowance + ",\"aiVisionMonthly\":" + (enabled ? 7 : 0) + "}}");
    }

    protected JsonNode message(String key, String content, int expected) throws Exception { return submit("messages", key, content, expected); }
    protected JsonNode draft(String key, String content, int expected) throws Exception { return submit("action-drafts", key, content, expected); }
    protected JsonNode submit(String route, String key, String content, int expected) throws Exception {
        MockHttpServletRequestBuilder request = as(post("/agent/conversations/{id}/" + route, conversation), actor);
        if (key != null) request.header("Idempotency-Key", key);
        return call(request, Map.of("content", content), expected);
    }

    protected JsonNode call(MockHttpServletRequestBuilder request, Object body, int expected) throws Exception {
        if (body != null) request.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString());
    }

    protected MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, Actor selected) {
        return request.header("Authorization", selected.bearer()).header("X-Farm-Id", selected.farm())
                .with(servlet -> { servlet.setRemoteAddr("metered-request-" + UUID.randomUUID()); return servlet; });
    }

    protected String key() { return YearMonth.now(ZoneOffset.UTC) + ":" + UUID.randomUUID(); }
    protected long counter(String column) {
        assertThat(column).isIn("used", "reserved");
        return jdbc.queryForObject("SELECT coalesce(sum(" + column + "),0) FROM farm_ai_usage_buckets WHERE farm_id=? AND meter='AGENT'", Long.class, actor.farm());
    }
    protected long messages() { return jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?", Long.class, conversation); }
    protected static AgentIntent advice() { return new AgentIntent(ReplyKind.ADVICE, "none", null, null, null, null, null, null); }
}
