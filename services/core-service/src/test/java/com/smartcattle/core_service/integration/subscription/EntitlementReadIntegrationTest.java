package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.subscription.repository.DefaultSubscriptionRepository;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.Instant;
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
    @Autowired DefaultSubscriptionRepository defaults;
    @Autowired EntityManager entities;

    record Actor(User user, UUID farm, String token) {
        String path() { return "/farms/" + farm + "/subscription/entitlements"; }
    }

    @BeforeEach void explicitTestPolicy() {
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class)).matches("agent_quota_it_[a-f0-9]{32}");
        EntitlementTestFixtures.configure(jdbc, defaultPlan());
    }

    @Test void ownerReceivesOnlyAggregatePolicyAndUsage() throws Exception {
        Actor owner = actor(null, "FARM_OWNER");
        actor(owner.farm(), "FIELD_WORKER");
        String body = mvc.perform(get(owner.path()).header("Authorization", owner.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("SUCCESS"))
                .andExpect(jsonPath("$.data.effective.farmId").value(owner.farm().toString()))
                .andExpect(jsonPath("$.data.effective.state").value("EXPLICIT"))
                .andExpect(jsonPath("$.data.effective.snapshot.policy.schemaVersion").value(2))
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

    @Test void unconfiguredPolicyIsDisclosedWithoutInventedUnlimitedLimits() throws Exception {
        Actor owner = actor(null, "FARM_OWNER");
        jdbc.update("UPDATE service_plans SET entitlement_policy=NULL,entitlement_policy_revision=0 WHERE is_default");
        mvc.perform(get(owner.path()).header("Authorization", owner.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.effective.state").value("UNCONFIGURED"))
                .andExpect(jsonPath("$.data.effective.snapshot").isEmpty())
                .andExpect(jsonPath("$.data.usage.workerSeats").value(0));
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

    @Test void legacyDisclosureHasFiniteExpiryAndNoFabricatedSnapshot() throws Exception {
        Actor owner = actor(null, "FARM_OWNER");
        UUID paid = UUID.randomUUID();
        jdbc.update("INSERT INTO service_plans(id,code,name,price,status) VALUES (?,?,'Legacy read fixture',10000,'DISABLED')",
                paid, "READ_" + paid);
        UUID subscription = jdbc.queryForObject("SELECT id FROM farm_subscriptions WHERE farm_id=?", UUID.class, owner.farm());
        Instant start = jdbc.queryForObject("SELECT migration_cutoff FROM subscription_entitlement_rollout", Timestamp.class)
                .toInstant().minusSeconds(60);
        Instant end = Instant.parse("2090-01-01T00:00:00Z");
        jdbc.update("UPDATE farm_subscriptions SET service_plan_id=?,started_at=?,expires_at=? WHERE id=?",
                paid, Timestamp.from(start), Timestamp.from(end), subscription);
        jdbc.update("""
                INSERT INTO subscription_entitlement_legacy_inventory(source_id,source_kind,farm_id,service_plan_id,
                    subscription_id,effective_at,expires_at,reviewed_at) VALUES (?,'SUBSCRIPTION',?,?,?,?,?,?)
                """, subscription, owner.farm(), paid, subscription, Timestamp.from(start), Timestamp.from(end), Timestamp.from(Instant.now()));
        jdbc.update("""
                INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,subscription_id,effective_at,expires_at,policy_origin)
                    VALUES (?,?,?,?,?,?,'LEGACY_COMPAT')
                """, UUID.randomUUID(), owner.farm(), paid, subscription, Timestamp.from(start), Timestamp.from(end));
        mvc.perform(get(owner.path()).header("Authorization", owner.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.effective.state").value("LEGACY_COMPAT"))
                .andExpect(jsonPath("$.data.effective.expiresAt").value("2090-01-01T00:00:00Z"))
                .andExpect(jsonPath("$.data.effective.snapshot").isEmpty());
    }

    @Test void missingPaidCoverageReturnsUnavailableRatherThanFreePolicy() throws Exception {
        Actor owner = actor(null, "FARM_OWNER");
        UUID paid = UUID.randomUUID();
        jdbc.update("INSERT INTO service_plans(id,code,name,price,status) VALUES (?,?,'Missing paid read fixture',10000,'DISABLED')",
                paid, "MISSING_" + paid);
        jdbc.update("UPDATE farm_subscriptions SET service_plan_id=?,expires_at='2090-01-01Z' WHERE farm_id=?", paid, owner.farm());
        mvc.perform(get(owner.path()).header("Authorization", owner.token()))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("SUBSCRIPTION_POLICY_UNAVAILABLE"));
    }

    private UUID defaultPlan() {
        return jdbc.queryForObject("SELECT id FROM service_plans WHERE is_default", UUID.class);
    }

    private Actor actor(UUID farm, String role) {
        String name = "read_" + UUID.randomUUID();
        User user = users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("test-only-unused-hash").build());
        if (farm == null) {
            farm = UUID.randomUUID();
            jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Entitlement read fixture')", farm);
            defaults.enroll(farm);
        }
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,?)",
                UUID.randomUUID(), farm, user.getId(), role);
        return new Actor(user, farm, "Bearer " + tokens.generateToken(user));
    }
}
