package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real JWT/filter/method-security boundary, confined to an owned test schema. */
@SpringBootTest(properties = "app.subscription.entitlements.mode=OBSERVE")
@AutoConfigureMockMvc
@Transactional
class SubscriptionObservationIntegrationTest {
    private static final String PATH = "/admin/subscription/observation";
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired JdbcTemplate jdbc;
    @Autowired MeterRegistry metrics;
    @Autowired JsonMapper json;

    @BeforeEach void resetOnlyObservationCountersInOwnedContext() {
        metrics.find("smartcattle.subscription.would_deny").counters().forEach(metrics::remove);
        metrics.find("smartcattle.ai.usage.would_deny").counters().forEach(metrics::remove);
    }

    @Test void anonymousCannotReadOperationalTelemetry() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
    }

    @Test void farmMembersCannotReadPlatformTelemetryEvenWithSelectedFarm() throws Exception {
        for (String role : new String[]{"FARM_OWNER", "FIELD_WORKER"}) {
            User actor = actor(false);
            UUID farm = UUID.randomUUID();
            jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Telemetry fixture')", farm);
            jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,?)",
                    UUID.randomUUID(), farm, actor.getId(), role);
            mvc.perform(get(PATH).header("Authorization", "Bearer " + tokens.generateToken(actor))
                    .header("X-Farm-Id", farm)).andExpect(status().isForbidden());
        }
    }

    @Test void adminSeesOnlyBoundedCounterDimensionsAndNoCatalogMutation() throws Exception {
        metrics.counter("smartcattle.subscription.would_deny", "reason", "SUBSCRIPTION_LIMIT_EXCEEDED",
                "target", "ACTIVE_CATTLE").increment(3);
        metrics.counter("smartcattle.ai.usage.would_deny", "reason", "AI_USAGE_LIMIT_EXCEEDED", "meter", "AGENT").increment(2);
        // Neither unrelated meters nor arbitrary labels may enter the application contract.
        metrics.counter("smartcattle.subscription.would_deny", "reason", "private-reason", "target", "private-farm-id").increment(99);
        metrics.counter("unrelated.private.metric", "credential", "not-for-response").increment();
        var plansBefore = jdbc.queryForList("SELECT * FROM service_plans ORDER BY id");
        long auditsBefore = jdbc.queryForObject("SELECT count(*) FROM service_plan_audit_logs", Long.class);
        var response = mvc.perform(get(PATH).header("Authorization", "Bearer " + tokens.generateToken(actor(true))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("SUCCESS"))
                .andExpect(jsonPath("$.data.mode").value("OBSERVE"))
                .andExpect(jsonPath("$.data.scope").value("PROCESS_LOCAL"))
                .andExpect(jsonPath("$.data.subscriptionWouldDeny.length()").value(1))
                .andExpect(jsonPath("$.data.subscriptionWouldDeny[0].reason").value("SUBSCRIPTION_LIMIT_EXCEEDED"))
                .andExpect(jsonPath("$.data.subscriptionWouldDeny[0].target").value("ACTIVE_CATTLE"))
                .andExpect(jsonPath("$.data.subscriptionWouldDeny[0].count").value(3.0))
                .andExpect(jsonPath("$.data.aiUsageWouldDeny[0].meter").value("AGENT"))
                .andExpect(jsonPath("$.data.aiUsageWouldDeny[0].count").value(2.0))
                .andReturn().getResponse();
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
        assertThat(response.getContentAsString()).doesNotContain("private-farm-id", "private-reason", "credential", "not-for-response");
        var data = json.readTree(response.getContentAsString()).path("data");
        assertThat(Instant.parse(data.path("processStartedAt").stringValue()))
                .isBeforeOrEqualTo(Instant.parse(data.path("collectedAt").stringValue()));
        assertThat(jdbc.queryForList("SELECT * FROM service_plans ORDER BY id")).isEqualTo(plansBefore);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM service_plan_audit_logs", Long.class)).isEqualTo(auditsBefore);
    }

    @Test void emptyRegistryIsAnEmptyProcessWindowNotACommercialReadinessClaim() throws Exception {
        mvc.perform(get(PATH).header("Authorization", "Bearer " + tokens.generateToken(actor(true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.subscriptionWouldDeny").isEmpty())
                .andExpect(jsonPath("$.data.aiUsageWouldDeny").isEmpty())
                .andExpect(jsonPath("$.data.ready").doesNotExist());
    }

    private User actor(boolean admin) {
        String name = "observation_" + UUID.randomUUID().toString().replace("-", "");
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test").password("unused")
                .platformRole(admin ? PlatformRole.SUPER_ADMIN : null).build());
    }
}
