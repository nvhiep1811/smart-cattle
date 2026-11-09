package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionCancellationActivationService;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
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
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"app.account-onboarding.enabled=true", "app.subscription.changes.scan-delay=PT24H"})
@AutoConfigureMockMvc
@Transactional
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FarmRestrictedAccessIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired SubscriptionCancellationActivationService cancellationActivation;
    private User owner;
    private User worker;
    private UUID farm;

    @BeforeEach void setup() {
        owner = account(); worker = account(); farm = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Restricted access fixture')", farm);
        membership(owner, "FARM_OWNER"); membership(worker, "FIELD_WORKER");
        jdbc.update("""
                UPDATE onboarding_policy_cutovers SET phase='ACTIVE',cutoff_at=CURRENT_TIMESTAMP,
                    manifest_sha256=?,captured_farm_count=0,activated_at=CURRENT_TIMESTAMP WHERE singleton
                """, "e".repeat(64));
        EntitlementTestFixtures.configure(jdbc, jdbc.queryForObject("SELECT id FROM service_plans WHERE is_default", UUID.class));
    }

    @Test void expiredPaidFarmWithoutFreeHasExplicitReadOnlySummary() throws Exception {
        expiredPaidSubscription("EXPIRED");
        mvc.perform(get("/farms/{farm}/subscription/entitlements", farm).header("Authorization", bearer(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.accessState").value("READ_ONLY"))
                .andExpect(jsonPath("$.data.effective").doesNotExist()).andExpect(jsonPath("$.data.aiUsage").doesNotExist());
        mvc.perform(get("/farms/{farm}", farm).header("Authorization", bearer(owner))).andExpect(status().isOk());
    }

    @Test void workerCanSeeReadOnlyStateButDoesNotGainBillingPermission() throws Exception {
        expiredPaidSubscription("EXPIRED");
        mvc.perform(get("/farms/{farm}/subscription/entitlements", farm).header("Authorization", bearer(worker)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.accessState").value("READ_ONLY"));
        mvc.perform(get("/farms/{farm}/subscription/active", farm).header("Authorization", bearer(worker)))
                .andExpect(status().isForbidden());
    }

    @Test void pendingSummaryIsOwnerOnlyAndDoesNotInventAnUnlimitedPolicy() throws Exception {
        jdbc.update("UPDATE farms SET status='PENDING_ACTIVATION' WHERE id=?", farm);
        mvc.perform(get("/farms/{farm}/subscription/entitlements", farm).header("Authorization", bearer(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.accessState").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.data.effective").doesNotExist()).andExpect(jsonPath("$.data.aiUsage").doesNotExist());
        mvc.perform(get("/farms/{farm}/subscription/entitlements", farm).header("Authorization", bearer(worker)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/farms/{farm}/subscription/entitlements", farm).header("Authorization", bearer(account())))
                .andExpect(status().isForbidden());
        mvc.perform(get("/farms/{farm}", farm).header("Authorization", bearer(owner))).andExpect(status().isForbidden());
    }

    @Test void allocatedFreeFarmStillHasEffectivePolicy() throws Exception {
        allocateFree();
        mvc.perform(get("/farms/{farm}/subscription/entitlements", farm).header("Authorization", bearer(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.accessState").value("FREE"))
                .andExpect(jsonPath("$.data.effective.state").value("EXPLICIT"));
    }

    @Test void pendingOwnerCanReadBillingLifecycleButWorkersCannot() throws Exception {
        jdbc.update("UPDATE farms SET status='PENDING_ACTIVATION' WHERE id=?", farm);
        mvc.perform(get("/farms/{farm}/subscription/lifecycle", farm).header("Authorization", bearer(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.active").doesNotExist())
                .andExpect(jsonPath("$.data.scheduledChanges").isEmpty());
        mvc.perform(get("/farms/{farm}/subscription/lifecycle", farm).header("Authorization", bearer(worker)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/farms/{farm}/subscription/lifecycle", farm).header("Authorization", bearer(account())))
                .andExpect(status().isForbidden());
    }

    @Test void billingLifecycleAndCanonicalAccessSummaryDistinguishReadOnlyFromProvedFree() throws Exception {
        mvc.perform(get("/farms/{farm}/subscription/lifecycle", farm).header("Authorization", bearer(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.active").doesNotExist());
        mvc.perform(get("/farms/{farm}/subscription/entitlements", farm).header("Authorization", bearer(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.accessState").value("READ_ONLY"));
        allocateFree();
        mvc.perform(get("/farms/{farm}/subscription/lifecycle", farm).header("Authorization", bearer(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.active").doesNotExist());
        mvc.perform(get("/farms/{farm}/subscription/entitlements", farm).header("Authorization", bearer(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.accessState").value("FREE"));
    }

    @Test void scheduledCancellationWithoutFreeDoesNotCreateDefaultSubscription() {
        UUID cancellation = cancellation();
        cancellationActivation.activateDue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_subscriptions WHERE farm_id=? AND status='ACTIVE'", Integer.class, farm)).isZero();
        assertThat(jdbc.queryForObject("SELECT resolution FROM farm_subscription_cancellations WHERE id=?", String.class, cancellation))
                .isEqualTo("SUBSCRIPTION_ENDED");
        assertThat(jdbc.queryForObject("SELECT status FROM farm_subscription_cancellations WHERE id=?", String.class, cancellation))
                .isEqualTo("APPLIED");
    }

    @Test void cancellationWithFreeProofPreservesDefaultEnrollment() {
        allocateFree();
        UUID cancellation = cancellation();
        cancellationActivation.activateDue();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM farm_subscriptions s JOIN service_plans p ON p.id=s.service_plan_id
                WHERE s.farm_id=? AND s.status='ACTIVE' AND p.is_default
                """, Integer.class, farm)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT resolution FROM farm_subscription_cancellations WHERE id=?", String.class, cancellation))
                .isEqualTo("DEFAULT_ENROLLED");
    }

    @Test void pendingOwnerCanReadAndEditSetupWithoutActivatingFarm() throws Exception {
        jdbc.update("UPDATE farms SET status='PENDING_ACTIVATION' WHERE id=?", farm);
        mvc.perform(get("/farms/{farm}/setup", farm).header("Authorization", bearer(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value(0))
                .andExpect(jsonPath("$.data.status").value("PENDING_ACTIVATION"));
        mvc.perform(patch("/farms/{farm}/setup", farm).header("Authorization", bearer(owner))
                        .header("Idempotency-Key", UUID.randomUUID()).contentType(APPLICATION_JSON)
                        .content("{\"expectedVersion\":0,\"name\":\"  Updated setup  \",\"address\":\"New address\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.name").value("Updated setup"))
                .andExpect(jsonPath("$.data.version").value(1)).andExpect(jsonPath("$.data.status").value("PENDING_ACTIVATION"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_subscriptions WHERE farm_id=?", Integer.class, farm)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM owner_free_allocations WHERE farm_id=?", Integer.class, farm)).isZero();
    }

    @Test void setupIsDeniedToWorkersAndOtherAccountsEvenWithFreeProof() throws Exception {
        allocateFree();
        for (User caller : new User[]{worker, account()}) {
            mvc.perform(get("/farms/{farm}/setup", farm).header("Authorization", bearer(caller))).andExpect(status().isForbidden());
            mvc.perform(patch("/farms/{farm}/setup", farm).header("Authorization", bearer(caller))
                            .header("Idempotency-Key", UUID.randomUUID()).contentType(APPLICATION_JSON)
                            .content("{\"expectedVersion\":0,\"name\":\"Wrong actor\"}"))
                    .andExpect(status().isForbidden());
        }
    }

    @Test void setupReplayReturnsOriginalSnapshotButNewRequestNeedsCurrentVersion() throws Exception {
        String key = UUID.randomUUID().toString();
        String body = "{\"expectedVersion\":0,\"name\":\"First setup\"}";
        mvc.perform(patch("/farms/{farm}/setup", farm).header("Authorization", bearer(owner))
                        .header("Idempotency-Key", key).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value(1));
        mvc.perform(patch("/farms/{farm}/setup", farm).header("Authorization", bearer(owner))
                        .header("Idempotency-Key", UUID.randomUUID()).contentType(APPLICATION_JSON)
                        .content("{\"expectedVersion\":1,\"address\":\"Later update\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value(2));
        mvc.perform(patch("/farms/{farm}/setup", farm).header("Authorization", bearer(owner))
                        .header("Idempotency-Key", key).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.address").doesNotExist());
        mvc.perform(patch("/farms/{farm}/setup", farm).header("Authorization", bearer(owner))
                        .header("Idempotency-Key", UUID.randomUUID()).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isConflict());
        mvc.perform(patch("/farms/{farm}/setup", farm).header("Authorization", bearer(owner))
                        .header("Idempotency-Key", key).contentType(APPLICATION_JSON)
                        .content("{\"expectedVersion\":0,\"name\":\"Different payload\"}"))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM operations_audit_logs WHERE farm_id=? AND action='FARM_SETUP_UPDATED'",
                Integer.class, farm)).isEqualTo(2);
    }

    @Test void setupReplayCannotBypassRevokedMembership() throws Exception {
        String key = UUID.randomUUID().toString();
        String body = "{\"expectedVersion\":0,\"name\":\"Authorized update\"}";
        mvc.perform(patch("/farms/{farm}/setup", farm).header("Authorization", bearer(owner))
                        .header("Idempotency-Key", key).contentType(APPLICATION_JSON).content(body)).andExpect(status().isOk());
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?", farm, owner.getId());
        mvc.perform(patch("/farms/{farm}/setup", farm).header("Authorization", bearer(owner))
                        .header("Idempotency-Key", key).contentType(APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
    }

    @Test void expiredSetupReceiptIsATombstoneAndNeverExecutesAgain() throws Exception {
        String key = UUID.randomUUID().toString();
        String body = "{\"expectedVersion\":0,\"address\":\"Recorded address\"}";
        mvc.perform(patch("/farms/{farm}/setup", farm).header("Authorization", bearer(owner))
                        .header("Idempotency-Key", key).contentType(APPLICATION_JSON).content(body)).andExpect(status().isOk());
        jdbc.update("UPDATE cattle_command_receipts SET response=NULL,response_redacted_at=CURRENT_TIMESTAMP WHERE farm_id=? AND command_key=?", farm, key);
        mvc.perform(patch("/farms/{farm}/setup", farm).header("Authorization", bearer(owner))
                        .header("Idempotency-Key", key).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_REPLAY_EXPIRED"));
        assertThat(jdbc.queryForObject("SELECT version FROM farms WHERE id=?", Long.class, farm)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM operations_audit_logs WHERE farm_id=? AND action='FARM_SETUP_UPDATED'", Integer.class, farm)).isEqualTo(1);
    }

    @Test void setupRejectsPrivilegeFieldsCoercedTypesMissingVersionAndInconsistentLocation() throws Exception {
        for (String body : new String[]{
                "{\"expectedVersion\":0,\"status\":\"ACTIVE\"}",
                "{\"expectedVersion\":0,\"ownerId\":\"forged\"}",
                "{\"expectedVersion\":0,\"name\":123}",
                "{\"expectedVersion\":\"0\",\"name\":\"Coerced\"}",
                "{\"expectedVersion\":0.5,\"name\":\"Fraction\"}",
                "{\"name\":\"No version\"}",
                "{\"expectedVersion\":0,\"name\":null}",
                "{\"expectedVersion\":0}",
                "{\"expectedVersion\":0,\"countryCode\":\"US\",\"provinceCode\":\"79\"}"}) {
            mvc.perform(patch("/farms/{farm}/setup", farm).header("Authorization", bearer(owner))
                            .header("Idempotency-Key", UUID.randomUUID()).contentType(APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        assertThat(jdbc.queryForObject("SELECT version FROM farms WHERE id=?", Long.class, farm)).isZero();
    }

    @Test void stoppedFarmCannotUseSetupAsReactivationPath() throws Exception {
        for (String state : new String[]{"SUSPENDED", "CLOSED"}) {
            jdbc.update("UPDATE farms SET status=? WHERE id=?", state, farm);
            mvc.perform(get("/farms/{farm}/setup", farm).header("Authorization", bearer(owner))).andExpect(status().isForbidden());
            mvc.perform(patch("/farms/{farm}/setup", farm).header("Authorization", bearer(owner))
                            .header("Idempotency-Key", UUID.randomUUID()).contentType(APPLICATION_JSON)
                            .content("{\"expectedVersion\":0,\"name\":\"No reactivation\"}"))
                    .andExpect(status().isForbidden());
        }
    }

    private UUID cancellation() {
        UUID subscription = expiredPaidSubscription("ACTIVE"), cancellation = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO farm_subscription_cancellations(id,farm_id,subscription_id,requested_by,effective_at,requested_at,status)
                SELECT ?,farm_id,id,?,expires_at,started_at,'SCHEDULED' FROM farm_subscriptions WHERE id=?
                """, cancellation, owner.getId(), subscription);
        return cancellation;
    }

    private UUID expiredPaidSubscription(String status) {
        UUID plan = UUID.randomUUID(), subscription = UUID.randomUUID();
        jdbc.update("INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status) VALUES (?,?,'Paid fixture',10000,'VND',1,'ACTIVE')",
                plan, "EXPIRED_" + plan);
        EntitlementTestFixtures.configure(jdbc, plan);
        jdbc.update("""
                INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at,expires_at)
                VALUES (?,?,?,?,CURRENT_TIMESTAMP-INTERVAL '31 days',CURRENT_TIMESTAMP-INTERVAL '1 minute')
                """, subscription, farm, plan, status);
        return subscription;
    }

    private void allocateFree() { jdbc.update("INSERT INTO owner_free_allocations(owner_user_id,farm_id) VALUES (?,?)", owner.getId(), farm); }
    private User account() {
        String name = "read_" + UUID.randomUUID();
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test").password("fixture-only").build());
    }
    private void membership(User user, String role) {
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,?)", UUID.randomUUID(), farm, user.getId(), role);
    }
    private String bearer(User user) { return "Bearer " + tokens.generateToken(user); }
}
