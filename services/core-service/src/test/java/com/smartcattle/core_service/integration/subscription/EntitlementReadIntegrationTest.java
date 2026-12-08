package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static com.smartcattle.core_service.integration.subscription.FormulaPlanAdminFixture.STANDARD_FORMULA;
import static com.smartcattle.core_service.integration.subscription.FormulaPlanAdminFixture.STANDARD_POLICY;
import static com.smartcattle.core_service.integration.subscription.FormulaPlanAdminFixture.STANDARD_STARTING_PRICE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "app.subscription.entitlements.mode=OBSERVE")
@AutoConfigureMockMvc
@Transactional
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class EntitlementReadIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanupSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired EntityManager entities;

    record Actor(User user, UUID farm, String token) {
        String path() { return "/farms/" + farm + "/subscription/entitlements"; }
    }

    @BeforeEach void isolatedSchema() {
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class)).matches("agent_quota_it_[a-f0-9]{32}");
    }

    @Test void ownerReceivesOnlyAggregatePolicyAndUsage() throws Exception {
        Actor owner = actor(null, "FARM_OWNER");
        Actor worker = actor(owner.farm(), "FIELD_WORKER");
        UUID otherFarm = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Same owner second farm')", otherFarm);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER'),(?,?,?,'FIELD_WORKER')",
                UUID.randomUUID(), otherFarm, owner.user().getId(), UUID.randomUUID(), otherFarm, worker.user().getId());
        String body = mvc.perform(get(owner.path()).header("Authorization", owner.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("SUCCESS"))
                .andExpect(jsonPath("$.data.effective.farmId").value(owner.farm().toString()))
                .andExpect(jsonPath("$.data.effective.state").value("EXPLICIT"))
                .andExpect(jsonPath("$.data.effective.snapshot.policy.schemaVersion").value(3))
                .andExpect(jsonPath("$.data.effective.snapshot.policy.limits.activeCattle").value(50))
                .andExpect(jsonPath("$.data.usage.activeCattle").value(0))
                .andExpect(jsonPath("$.data.usage.workerSeats").value(1))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(owner.user().getEmail(), owner.user().getId().toString(),
                "tokenVersion", "providerRequest", "apiKey", "password");
    }

    @Test void activeWorkerCanReadTheSameAggregate() throws Exception {
        Actor owner = actor(null, "FARM_OWNER");
        Actor worker = actor(owner.farm(), "FIELD_WORKER");
        mvc.perform(get(worker.path()).header("Authorization", worker.token()).header("X-Farm-Id", worker.farm()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.usage.workerSeats").value(1));
    }

    @Test void observeDoesNotClaimEnforcement() throws Exception {
        Actor owner = actor(null, "FARM_OWNER");
        mvc.perform(get(owner.path()).header("Authorization", owner.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.mode").value("OBSERVE"));
    }

    @Test void otherFarmCannotReadEntitlements() throws Exception {
        Actor owner = actor(null, "FARM_OWNER"), other = actor(null, "FARM_OWNER");
        String body = mvc.perform(get(other.path()).header("Authorization", owner.token()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(other.farm().toString(), "workerSeats", "policyRevision");
    }

    @Test void anonymousCannotReadEntitlements() throws Exception {
        mvc.perform(get(actor(null, "FARM_OWNER").path())).andExpect(status().isUnauthorized());
    }

    @Test void mismatchedHeaderIsInvalidNotAnotherFarmSelection() throws Exception {
        Actor owner = actor(null, "FARM_OWNER");
        mvc.perform(get(owner.path()).header("Authorization", owner.token()).header("X-Farm-Id", UUID.randomUUID()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test void missingFreeFormulaReturnsPolicyUnavailable() throws Exception {
        Actor owner = actor(null, "FARM_OWNER");
        jdbc.update("UPDATE service_plans SET formula=NULL,formula_revision=0 WHERE is_default");
        mvc.perform(get(owner.path()).header("Authorization", owner.token()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SUBSCRIPTION_POLICY_UNAVAILABLE"))
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @Test void disabledMembershipCannotReadPolicy() throws Exception {
        Actor owner = actor(null, "FARM_OWNER");
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE user_id=?", owner.user().getId());
        entities.clear();
        mvc.perform(get(owner.path()).header("Authorization", owner.token())).andExpect(status().isForbidden());
    }

    @Test void suspendedFarmCannotReadPolicy() throws Exception {
        Actor owner = actor(null, "FARM_OWNER");
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", owner.farm());
        entities.clear();
        mvc.perform(get(owner.path()).header("Authorization", owner.token())).andExpect(status().isForbidden());
    }

    @Test void missingForeignFarmDoesNotRevealWhetherItExists() throws Exception {
        Actor owner = actor(null, "FARM_OWNER");
        mvc.perform(get("/farms/" + UUID.randomUUID() + "/subscription/entitlements")
                        .header("Authorization", owner.token()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.data").isEmpty());
    }

    @Test void paidOwnerSnapshotHasFiniteExpiryAndSurvivesCatalogChanges() throws Exception {
        Actor owner = actor(null, "FARM_OWNER");
        UUID paid = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status,formula,formula_revision)
                VALUES (?,?,'Standard read fixture',?,'VND',12,'ACTIVE',?::jsonb,1)
                """, paid, "READ_" + paid, STANDARD_STARTING_PRICE, STANDARD_FORMULA);
        Instant start = Instant.now().truncatedTo(ChronoUnit.SECONDS).minus(30, ChronoUnit.DAYS);
        Instant end = start.plus(365, ChronoUnit.DAYS);
        jdbc.update("""
                INSERT INTO owner_plan_terms(id,owner_user_id,service_plan_id,herd_size,price_vnd,effective_at,expires_at,
                    policy_snapshot,policy_revision) VALUES (?,?,?,50,?,?,?,?::jsonb,1)
                """, UUID.randomUUID(), owner.user().getId(), paid, STANDARD_STARTING_PRICE,
                Timestamp.from(start), Timestamp.from(end), STANDARD_POLICY);
        jdbc.update("UPDATE service_plans SET status='DISABLED',formula=NULL,formula_revision=2 WHERE id=?", paid);

        mvc.perform(get(owner.path()).header("Authorization", owner.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.effective.state").value("EXPLICIT"))
                .andExpect(jsonPath("$.data.effective.planId").value(paid.toString()))
                .andExpect(jsonPath("$.data.effective.expiresAt").value(end.toString()))
                .andExpect(jsonPath("$.data.effective.snapshot.policyRevision").value(1))
                .andExpect(jsonPath("$.data.effective.snapshot.policy.schemaVersion").value(3))
                .andExpect(jsonPath("$.data.effective.snapshot.policy.limits.farms").value(3));
    }

    private Actor actor(UUID farm, String role) {
        String name = "read_" + UUID.randomUUID();
        User user = users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("test-only-unused-hash").build());
        if (farm == null) {
            farm = UUID.randomUUID();
            jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Entitlement read fixture')", farm);
        }
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,?)",
                UUID.randomUUID(), farm, user.getId(), role);
        return new Actor(user, farm, "Bearer " + tokens.generateToken(user));
    }
}
