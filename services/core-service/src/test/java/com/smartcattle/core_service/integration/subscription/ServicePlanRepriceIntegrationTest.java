package com.smartcattle.core_service.integration.subscription;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** UC38: repricing updates the catalog price for future orders/renewals while keeping existing snapshots intact. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ServicePlanRepriceIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    private static final UUID DEFAULT_PLAN = UUID.fromString("00000000-0000-0000-0000-000000000001");

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;

    @Test void repricesSoldPublishedPlanAndPreservesExistingSubscriptionAndOrderSnapshot() throws Exception {
        UUID id = plan("ACTIVE", 499000);
        UUID farm = UUID.randomUUID();
        User owner = createUser(false);
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Repriced plan farm')", farm);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",
                UUID.randomUUID(), farm, owner.getId());
        jdbc.update("INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at) VALUES (?,?,?,'ACTIVE',CURRENT_TIMESTAMP)",
                UUID.randomUUID(), farm, id);
        UUID orderId = UUID.randomUUID();
        String offerJson = """
                {"id":"%s","code":"OLD","name":"Pro","price":499000,"currency":"VND","billingPeriodMonths":1,"defaultPlan":false,"features":[],"limits":{},"version":0}
                """.formatted(id);
        jdbc.update("""
                INSERT INTO subscription_orders(id,farm_id,actor_id,idempotency_key,plan_id,plan_version,operation,offer,
                    status,created_at,expires_at,entitlement_policy_snapshot,entitlement_policy_revision,entitlement_policy_origin)
                VALUES (?,?,?,?,?,0,'PURCHASE',?::jsonb,'PREPARED',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP + interval '15 minutes',
                    '{"schemaVersion":2,"capabilities":[],"limits":{"activeCattle":null,"workerSeats":null,"aiAgentMonthly":0,"aiVisionMonthly":0}}'::jsonb,1,'EXPLICIT')
                """, orderId, farm, owner.getId(), "reprice-order-" + orderId, id, offerJson);

        String admin = token(true);
        mvc.perform(patch(route(id)).header("Authorization", admin).contentType("application/json")
                        .content(body(0, 599000)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.plan.price").value(599000))
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.policyRevision").value(1))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.hasSubscriptionHistory").value(true));

        assertThat(jdbc.queryForObject("SELECT price FROM service_plans WHERE id=?", BigDecimal.class, id))
                .isEqualByComparingTo("599000");
        assertThat(jdbc.queryForObject("SELECT offer->>'price' FROM subscription_orders WHERE id=?", String.class, orderId))
                .isEqualTo("499000");
        assertThat(jdbc.queryForObject("SELECT status FROM farm_subscriptions WHERE farm_id=?", String.class, farm))
                .isEqualTo("ACTIVE");
        assertThat(jdbc.queryForMap("""
                SELECT detail->'before'->'plan'->>'price' AS before, detail->'after'->'plan'->>'price' AS after
                FROM service_plan_audit_logs WHERE plan_id=? AND action='UPDATE_PRICE'
                """, id)).containsEntry("before", "499000.00").containsEntry("after", "599000.00");

        mvc.perform(get("/admin/service-plans").header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.plan.id=='" + id + "')].hasSubscriptionHistory").value(org.hamcrest.Matchers.contains(true)));
        assertThat(mvc.perform(get("/service-plans")).andReturn().getResponse().getContentAsString()).contains("599000");
    }

    @Test void samePriceIsIdempotentNoOpAndUnboughtDraftReportsNoHistory() throws Exception {
        UUID id = plan("DISABLED", 250000);
        String admin = token(true);
        mvc.perform(patch(route(id)).header("Authorization", admin).contentType("application/json")
                        .content(body(0, 250000)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(0))
                .andExpect(jsonPath("$.data.hasSubscriptionHistory").value(false));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM service_plan_audit_logs WHERE plan_id=?", Integer.class, id)).isZero();
    }

    @Test void protectsDefaultPlanAndRejectsInvalidStaleOrUnauthorizedRequests() throws Exception {
        UUID id = plan("ACTIVE", 300000);
        String admin = token(true);
        long defaultVersion = jdbc.queryForObject("SELECT version FROM service_plans WHERE id=?", Long.class, DEFAULT_PLAN);
        mvc.perform(patch(route(DEFAULT_PLAN)).header("Authorization", admin).contentType("application/json")
                .content(body(defaultVersion, 10000))).andExpect(status().isConflict());

        mvc.perform(patch(route(id)).header("Authorization", admin).contentType("application/json")
                .content(body(0, 350000))).andExpect(status().isOk());
        mvc.perform(patch(route(id)).header("Authorization", admin).contentType("application/json")
                .content(body(0, 400000))).andExpect(status().isConflict());
        mvc.perform(patch(route(id)).header("Authorization", admin).contentType("application/json")
                .content(body(1, 0))).andExpect(status().isBadRequest());
        mvc.perform(patch(route(id)).header("Authorization", admin).contentType("application/json")
                .content("{\"expectedVersion\":1,\"price\":100.5}")).andExpect(status().isBadRequest());
        mvc.perform(patch(route(id)).header("Authorization", admin).contentType("application/json")
                .content("{\"price\":400000}")).andExpect(status().isBadRequest());
        mvc.perform(patch(route(id)).contentType("application/json")
                .content(body(1, 400000))).andExpect(status().isUnauthorized());
        mvc.perform(patch(route(id)).header("Authorization", token(false)).contentType("application/json")
                .content(body(1, 400000))).andExpect(status().isForbidden());
        mvc.perform(patch(route(UUID.randomUUID())).header("Authorization", admin).contentType("application/json")
                .content(body(0, 400000))).andExpect(status().isNotFound());
    }

    private UUID plan(String status, long price) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status,
                    entitlement_policy_revision,entitlement_policy)
                VALUES (?,?,'Pro',?,'VND',1,?,1,
                    '{"schemaVersion":2,"capabilities":[],"limits":{"activeCattle":null,"workerSeats":null,"aiAgentMonthly":0,"aiVisionMonthly":0}}'::jsonb)
                """, id, "REPRICE_" + id.toString().replace("-", "").toUpperCase(Locale.ROOT), price, status);
        return id;
    }

    private User createUser(boolean admin) {
        String name = "reprice_" + UUID.randomUUID();
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused-test-hash").platformRole(admin ? PlatformRole.SUPER_ADMIN : null).build());
    }

    private String token(boolean admin) { return "Bearer " + tokens.generateToken(createUser(admin)); }
    private String route(UUID id) { return "/admin/service-plans/" + id + "/price"; }
    private String body(long version, long price) throws Exception {
        return json.writeValueAsString(Map.of("expectedVersion", version, "price", price));
    }
}
