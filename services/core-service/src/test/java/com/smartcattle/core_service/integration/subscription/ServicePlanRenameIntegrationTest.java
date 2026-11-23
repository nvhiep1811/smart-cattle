package com.smartcattle.core_service.integration.subscription;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** UC38: renaming a plan changes its display name only, even once farms have bought it. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ServicePlanRenameIntegrationTest {
    private static final UUID DEFAULT_PLAN = UUID.fromString("00000000-0000-0000-0000-000000000001");

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;

    @Test void renamesSoldPublishedPlanWithoutTouchingPriceLimitsOrSubscriptions() throws Exception {
        UUID id = plan("ACTIVE");
        UUID farm = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Renamed plan farm')", farm);
        jdbc.update("INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at) VALUES (?,?,?,'ACTIVE',CURRENT_TIMESTAMP)",
                UUID.randomUUID(), farm, id);

        mvc.perform(patch(route(id)).header("Authorization", token(true)).contentType("application/json")
                        .content(rename(0, "  Tiêu chuẩn  ")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.plan.name").value("Tiêu chuẩn"))
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.policyRevision").value(1))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));

        assertThat(jdbc.queryForMap("SELECT name,price,billing_period_months,entitlement_policy_revision FROM service_plans WHERE id=?", id))
                .containsEntry("name", "Tiêu chuẩn").containsEntry("billing_period_months", 1)
                .containsEntry("entitlement_policy_revision", 1L);
        assertThat(jdbc.queryForObject("SELECT price FROM service_plans WHERE id=?", Integer.class, id)).isEqualTo(1000);
        assertThat(jdbc.queryForObject("SELECT status FROM farm_subscriptions WHERE farm_id=?", String.class, farm)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForMap("""
                SELECT detail->'before'->'plan'->>'name' AS before, detail->'after'->'plan'->>'name' AS after
                FROM service_plan_audit_logs WHERE plan_id=? AND action='RENAME'
                """, id)).containsEntry("before", "Initial").containsEntry("after", "Tiêu chuẩn");
        assertThat(mvc.perform(get("/service-plans")).andReturn().getResponse().getContentAsString()).contains("Tiêu chuẩn");
    }

    @Test void renamesTheDefaultPlan() throws Exception {
        long version = jdbc.queryForObject("SELECT version FROM service_plans WHERE id=?", Long.class, DEFAULT_PLAN);
        mvc.perform(patch(route(DEFAULT_PLAN)).header("Authorization", token(true)).contentType("application/json")
                        .content(rename(version, "Miễn phí")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.plan.name").value("Miễn phí"));
        assertThat(jdbc.queryForObject("SELECT is_default FROM service_plans WHERE id=?", Boolean.class, DEFAULT_PLAN)).isTrue();
    }

    @Test void sameNameIsANoOpWithoutVersionOrAudit() throws Exception {
        UUID id = plan("DISABLED");
        mvc.perform(patch(route(id)).header("Authorization", token(true)).contentType("application/json")
                        .content(rename(0, "Initial")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value(0));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM service_plan_audit_logs WHERE plan_id=?", Integer.class, id)).isZero();
    }

    @Test void rejectsStaleBlankLongUnauthorizedAndMissing() throws Exception {
        UUID id = plan("ACTIVE");
        String admin = token(true);
        mvc.perform(patch(route(id)).header("Authorization", admin).contentType("application/json")
                .content(rename(0, "First"))).andExpect(status().isOk());
        mvc.perform(patch(route(id)).header("Authorization", admin).contentType("application/json")
                .content(rename(0, "Second"))).andExpect(status().isConflict());
        mvc.perform(patch(route(id)).header("Authorization", admin).contentType("application/json")
                .content(rename(1, "   "))).andExpect(status().isBadRequest());
        mvc.perform(patch(route(id)).header("Authorization", admin).contentType("application/json")
                .content(rename(1, "x".repeat(151)))).andExpect(status().isBadRequest());
        mvc.perform(patch(route(id)).header("Authorization", admin).contentType("application/json")
                .content("{\"name\":\"No version\"}")).andExpect(status().isBadRequest());
        mvc.perform(patch(route(id)).contentType("application/json")
                .content(rename(1, "Anonymous"))).andExpect(status().isUnauthorized());
        mvc.perform(patch(route(id)).header("Authorization", token(false)).contentType("application/json")
                .content(rename(1, "Owner"))).andExpect(status().isForbidden());
        mvc.perform(patch(route(UUID.randomUUID())).header("Authorization", admin).contentType("application/json")
                .content(rename(0, "Nobody"))).andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("SELECT name FROM service_plans WHERE id=?", String.class, id)).isEqualTo("First");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM service_plan_audit_logs WHERE plan_id=?", Integer.class, id)).isEqualTo(1);
    }

    private UUID plan(String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status,
                    entitlement_policy_revision,entitlement_policy)
                VALUES (?,?,'Initial',1000,'VND',1,?,1,
                    '{"schemaVersion":2,"capabilities":[],"limits":{"activeCattle":null,"workerSeats":null,"aiAgentMonthly":0,"aiVisionMonthly":0}}'::jsonb)
                """, id, "RENAME_" + id.toString().replace("-", "").toUpperCase(Locale.ROOT), status);
        return id;
    }

    private String token(boolean admin) {
        String name = "rename_" + UUID.randomUUID();
        User user = users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused-test-hash").platformRole(admin ? PlatformRole.SUPER_ADMIN : null).build());
        return "Bearer " + tokens.generateToken(user);
    }

    private String route(UUID id) { return "/admin/service-plans/" + id + "/name"; }

    private String rename(long version, String name) throws Exception {
        return json.writeValueAsString(Map.of("expectedVersion", version, "name", name));
    }
}
