package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class PlanPolicyAdminIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;

    private static final String POLICY = """
            {"schemaVersion":1,"capabilities":["AI_AGENT"],"limits":{"activeCattle":0,"workerSeats":null}}
            """;

    @Test
    void nonAdminCannotReadOrWritePolicy() throws Exception {
        UUID plan = plan("DISABLED");
        mvc.perform(get(path(plan))).andExpect(status().isUnauthorized());
        mvc.perform(put(path(plan)).contentType("application/json").content(update(0, POLICY)))
                .andExpect(status().isUnauthorized());
        for (String role : new String[] {"FARM_OWNER", "FIELD_WORKER"}) {
            User user = actor(false);
            UUID farm = UUID.randomUUID();
            jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Authorization fixture')", farm);
            jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,?)", UUID.randomUUID(), farm, user.getId(), role);
            String token = "Bearer " + tokens.generateToken(user);
            mvc.perform(get(path(plan)).header("Authorization", token)).andExpect(status().isForbidden());
            mvc.perform(put(path(plan)).header("Authorization", token).contentType("application/json").content(update(0, POLICY)))
                    .andExpect(status().isForbidden());
        }
        assertThat(auditCount(plan)).isZero();
    }

    @Test
    void updatesDefaultPolicyIndependentlyAndAuditsBeforeAndAfter() throws Exception {
        UUID plan = jdbc.queryForObject("SELECT id FROM service_plans WHERE is_default", UUID.class);
        long version = jdbc.queryForObject("SELECT version FROM service_plans WHERE id=?", Long.class, plan);
        long revision = jdbc.queryForObject("SELECT entitlement_policy_revision FROM service_plans WHERE id=?", Long.class, plan);
        var metadata = jdbc.queryForMap("SELECT price,code,features,limits,status FROM service_plans WHERE id=?", plan);
        String token = "Bearer " + tokens.generateToken(actor(true));
        mvc.perform(put(path(plan)).header("Authorization", token).contentType("application/json").content(update(version, POLICY)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.state").value("EXPLICIT"))
                .andExpect(jsonPath("$.data.planVersion").value(version + 1))
                .andExpect(jsonPath("$.data.policyRevision").value(revision + 1));
        mvc.perform(get(path(plan)).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.policy.limits.activeCattle").value(0));
        assertThat(jdbc.queryForMap("SELECT price,code,features,limits,status FROM service_plans WHERE id=?", plan)).isEqualTo(metadata);
        assertThat(jdbc.queryForObject("SELECT detail->'before'->>'planVersion' FROM service_plan_audit_logs WHERE plan_id=? AND action='UPDATE_POLICY'", String.class, plan))
                .isEqualTo(Long.toString(version));
        assertThat(jdbc.queryForObject("SELECT detail->'after'->>'policyRevision' FROM service_plan_audit_logs WHERE plan_id=? AND action='UPDATE_POLICY'", String.class, plan))
                .isEqualTo(Long.toString(revision + 1));
    }

    @Test
    void staleVersionDoesNotWritePolicyOrAudit() throws Exception {
        UUID plan = plan("DISABLED");
        String token = "Bearer " + tokens.generateToken(actor(true));
        mvc.perform(put(path(plan)).header("Authorization", token).contentType("application/json").content(update(0, POLICY)))
                .andExpect(status().isOk());
        String saved = jdbc.queryForObject("SELECT entitlement_policy::text FROM service_plans WHERE id=?", String.class, plan);
        mvc.perform(put(path(plan)).header("Authorization", token).contentType("application/json").content(update(0, POLICY.replace("\"activeCattle\":0", "\"activeCattle\":5"))))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT entitlement_policy::text FROM service_plans WHERE id=?", String.class, plan)).isEqualTo(saved);
        assertThat(auditCount(plan)).isEqualTo(1);
        String adminBody = mvc.perform(get("/admin/service-plans").header("Authorization", token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode row = responseRow(adminBody, plan, true);
        assertThat(row.path("policyState").isString()).as("Admin exposes the typed policy state").isTrue();
        assertThat(row.path("policyState").stringValue()).isEqualTo("EXPLICIT");
        assertThat(row.path("policyRevision").longValue()).isEqualTo(1L);
    }

    @Test
    void rejectsMissingDuplicateOrUnknownPolicyFieldsWithoutWriting() throws Exception {
        UUID plan = plan("DISABLED");
        String token = "Bearer " + tokens.generateToken(actor(true));
        for (String invalid : new String[] {
                update(0, POLICY.replace("\"workerSeats\":null", "\"other\":null")),
                update(0, POLICY.replace("\"activeCattle\":0", "\"activeCattle\":0,\"activeCattle\":5")),
                update(0, POLICY.replace("\"AI_AGENT\"", "\"UNKNOWN\"")),
                update(0, POLICY).replace("\"expectedVersion\":0", "\"expectedVersion\":0,\"expectedVersion\":1"),
                "{\"policy\":" + POLICY + "}", update(-1, POLICY)}) {
            mvc.perform(put(path(plan)).header("Authorization", token).contentType("application/json").content(invalid))
                    .andExpect(status().isBadRequest());
        }
        assertThat(auditCount(plan)).isZero();
        assertThat(jdbc.queryForObject("SELECT entitlement_policy_revision FROM service_plans WHERE id=?", Long.class, plan)).isZero();
    }

    @Test
    void unknownPlanIsNotFoundAndUnconfiguredPolicyIsExplicitlyReported() throws Exception {
        String token = "Bearer " + tokens.generateToken(actor(true));
        mvc.perform(get(path(UUID.randomUUID())).header("Authorization", token)).andExpect(status().isNotFound());
        mvc.perform(get(path(plan("DISABLED"))).header("Authorization", token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.state").value("UNCONFIGURED"));
    }

    @Test
    void newPublicationRequiresPolicyEvenInOffMode() throws Exception {
        UUID plan = plan("DISABLED");
        String token = "Bearer " + tokens.generateToken(actor(true));
        mvc.perform(patch("/admin/service-plans/" + plan + "/status").header("Authorization", token)
                .contentType("application/json").content("{\"expectedVersion\":0,\"status\":\"ACTIVE\"}"))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT status FROM service_plans WHERE id=?", String.class, plan)).isEqualTo("DISABLED");
    }

    @Test
    void existingUnconfiguredOfferRemainsVisibleButNotPurchasable() throws Exception {
        UUID plan = plan("ACTIVE");
        String body = mvc.perform(get("/service-plans")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).contains(plan.toString());
        // Assert on the matching offer, not an unrelated default plan.
        JsonNode row = responseRow(body, plan, false);
        assertThat(row.path("policyState").stringValue()).isEqualTo("UNCONFIGURED");
        assertThat(row.path("purchasable").booleanValue()).isFalse();
    }

    @Test void schemaTwoRoundTripsMonthlyValuesThroughAdminHttp() throws Exception {
        UUID plan = plan("DISABLED");
        String token = "Bearer " + tokens.generateToken(actor(true));
        String policy = """
                {"schemaVersion":2,"capabilities":["AI_AGENT"],
                 "limits":{"activeCattle":null,"workerSeats":null,"aiAgentMonthly":31,"aiVisionMonthly":0}}
                """;
        mvc.perform(put(path(plan)).header("Authorization", token).contentType("application/json").content(update(0, policy)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.policy.schemaVersion").value(2))
                .andExpect(jsonPath("$.data.policy.limits.aiAgentMonthly").value(31))
                .andExpect(jsonPath("$.data.policy.limits.aiVisionMonthly").value(0));
        mvc.perform(get(path(plan)).header("Authorization", token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.policy.limits.aiAgentMonthly").value(31));
        assertThat(auditCount(plan)).isEqualTo(1);
    }

    @Test void schemaOneAdminHttpDoesNotEmitNewNullQuotaFields() throws Exception {
        UUID plan = plan("DISABLED");
        String token = "Bearer " + tokens.generateToken(actor(true));
        mvc.perform(put(path(plan)).header("Authorization", token).contentType("application/json").content(update(0, POLICY)))
                .andExpect(status().isOk());
        String body = mvc.perform(get(path(plan)).header("Authorization", token)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode limits = JsonMapper.builder().build().readTree(body).path("data").path("policy").path("limits");
        assertThat(limits.size()).isEqualTo(2);
        assertThat(limits.path("workerSeats").isNull()).isTrue();
    }

    private UUID plan(String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status) VALUES (?,?,'Policy fixture',120000,'VND',1,?)", id, "POLICY_" + id, status);
        return id;
    }

    private User actor(boolean admin) {
        String name = "policy_" + UUID.randomUUID();
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("test-only-unused-hash").platformRole(admin ? PlatformRole.SUPER_ADMIN : null).build());
    }

    private int auditCount(UUID plan) {
        return jdbc.queryForObject("SELECT count(*) FROM service_plan_audit_logs WHERE plan_id=?", Integer.class, plan);
    }

    private String path(UUID plan) { return "/admin/service-plans/" + plan + "/policy"; }
    private String update(long version, String policy) { return "{\"expectedVersion\":" + version + ",\"policy\":" + policy + "}"; }

    private JsonNode responseRow(String body, UUID id, boolean admin) {
        for (JsonNode row : JsonMapper.builder().build().readTree(body).path("data")) {
            JsonNode plan = admin ? row.path("plan") : row;
            if (id.toString().equals(plan.path("id").stringValue())) return row;
        }
        throw new AssertionError("Response does not contain the fixture plan " + id);
    }
}
