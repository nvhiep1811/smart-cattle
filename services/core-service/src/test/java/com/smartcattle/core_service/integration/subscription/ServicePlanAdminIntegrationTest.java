package com.smartcattle.core_service.integration.subscription;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.subscription.dto.CreateServicePlanRequest;
import com.smartcattle.core_service.domain.subscription.service.ServicePlanAdminService;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import jakarta.persistence.EntityManager;
import java.util.Map;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterAll;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ServicePlanAdminIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired EntityManager entities;
    @Autowired ServicePlanAdminService service;

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void auditFailureRollsBackPlanInsert() throws Exception {
        String code = "ROLLBACK_" + UUID.randomUUID().toString().replace("-", "").toUpperCase(Locale.ROOT);
        User actor = actor(true);
        var authentication = new UsernamePasswordAuthenticationToken(actor, null,
                List.of(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN")));
        authentication.setDetails(new AuthenticationOrigin(actor.getId(), actor.getTokenVersion(), 0));
        SecurityContextHolder.getContext().setAuthentication(authentication);
        // Fail only this valid actor's audit, after authorization and the real plan INSERT.
        String schema = jdbc.queryForObject("SELECT current_schema()", String.class);
        assertThat(schema).matches("agent_quota_it_[a-f0-9]{32}");
        String constraint = "f03_insert_audit_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("ALTER TABLE " + schema + ".service_plan_audit_logs ADD CONSTRAINT " + constraint
                + " CHECK (actor_id <> '" + actor.getId() + "'::uuid) NOT VALID");
        try {
            CreateServicePlanRequest request = json.readValue(payload(code), CreateServicePlanRequest.class);
            assertThatThrownBy(() -> service.createDraft(request)).isInstanceOf(DataIntegrityViolationException.class);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM service_plans WHERE code=?", Integer.class, code)).isZero();
        } finally {
            SecurityContextHolder.clearContext();
            jdbc.execute("ALTER TABLE " + schema + ".service_plan_audit_logs DROP CONSTRAINT " + constraint);
        }
    }

    private User actor(boolean admin) {
        String name = "plan_" + UUID.randomUUID();
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("test-only-unused-hash").platformRole(admin ? PlatformRole.SUPER_ADMIN : null).build());
    }

    private String payload(String code) throws Exception {
        return json.writeValueAsString(Map.of("code", code, "name", "Gói thử nghiệm"));
    }

    @Test void administratorCreatesUnpublishedOfferWithAudit() throws Exception {
        var admin = actor(true);
        String code = "TEST_" + UUID.randomUUID().toString().replace("-", "").toUpperCase(Locale.ROOT);
        String body = mvc.perform(post("/admin/service-plans").header("Authorization", "Bearer " + tokens.generateToken(admin))
                .contentType("application/json").content(payload(code)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.status").value("DISABLED"))
                .andExpect(jsonPath("$.data.plan.currency").value("VND"))
                .andExpect(jsonPath("$.data.plan.billingPeriodMonths").value(12))
                .andExpect(jsonPath("$.data.plan.price").value(0))
                .andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(json.readTree(body).path("data").path("plan").path("id").asText());
        assertThat(jdbc.queryForObject("SELECT actor_id FROM service_plan_audit_logs WHERE plan_id=?", UUID.class, id))
                .isEqualTo(admin.getId());
        assertThat(jdbc.queryForObject("SELECT detail->>'code' FROM service_plan_audit_logs WHERE plan_id=?", String.class, id))
                .isEqualTo(code);
        String publicBody = mvc.perform(get("/service-plans")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(publicBody).doesNotContain(code);
        String adminBody = mvc.perform(get("/admin/service-plans").header("Authorization", "Bearer " + tokens.generateToken(admin)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(adminBody).contains(code);
    }

    @Test void rejectsAnonymousAndNonAdminReadsAndWrites() throws Exception {
        var ordinary = actor(false);
        mvc.perform(get("/admin/service-plans")).andExpect(status().isUnauthorized());
        mvc.perform(post("/admin/service-plans").contentType("application/json").content(payload("TEST")))
                .andExpect(status().isUnauthorized());
        String token = "Bearer " + tokens.generateToken(ordinary);
        mvc.perform(get("/admin/service-plans").header("Authorization", token)).andExpect(status().isForbidden());
        mvc.perform(post("/admin/service-plans").header("Authorization", token)
                .contentType("application/json").content(payload("TEST"))).andExpect(status().isForbidden());
    }

    @Test void rejectsLegacyPricingAndDuplicateCodeWithoutExtraAudit() throws Exception {
        String token = "Bearer " + tokens.generateToken(actor(true));
        for (String invalid : List.of(payload("invalid-code"),
                "{\"code\":\"TEST\",\"name\":\" \"}",
                "{\"code\":\"TEST\",\"name\":\"Gói thử nghiệm\",\"price\":1000}",
                "{\"code\":\"TEST\",\"name\":\"Gói thử nghiệm\",\"billingPeriodMonths\":12}")) {
            mvc.perform(post("/admin/service-plans").header("Authorization", token)
                    .contentType("application/json").content(invalid)).andExpect(status().isBadRequest());
        }
        String code = "TEST_" + UUID.randomUUID().toString().replace("-", "").toUpperCase(Locale.ROOT);
        String valid = payload(code);
        mvc.perform(post("/admin/service-plans").header("Authorization", token)
                .contentType("application/json").content(valid)).andExpect(status().isCreated());
        mvc.perform(post("/admin/service-plans").header("Authorization", token)
                .contentType("application/json").content(valid)).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM service_plan_audit_logs WHERE detail->>'code'=?", Integer.class, code))
                .isEqualTo(1);
    }

    @Test void revokedAdminTokenCannotManageCatalog() throws Exception {
        var admin = actor(true);
        String token = "Bearer " + tokens.generateToken(admin);
        jdbc.update("UPDATE users SET platform_role=NULL WHERE id=?", admin.getId());
        entities.clear();
        mvc.perform(get("/admin/service-plans").header("Authorization", token)).andExpect(status().isForbidden());
    }
}
