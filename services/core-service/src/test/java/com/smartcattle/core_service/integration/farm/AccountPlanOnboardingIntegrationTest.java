package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository;
import com.smartcattle.core_service.integration.email.EmailOutboxPayloadCipher;
import com.smartcattle.core_service.domain.platform.activity.UserActivityRecorder;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.MultiFarmTestFixture;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"app.account-onboarding.enabled=true", "app.farm-creation.enabled=true",
        "app.subscription.entitlements.mode=OBSERVE"})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AccountPlanOnboardingIntegrationTest extends MultiFarmTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @Autowired OwnerPlanTermRepository terms;
    @Autowired EmailOutboxPayloadCipher cipher;

    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll
    static void cleanup(@Autowired JdbcTemplate jdbc, @Autowired UserActivityRecorder activity) {
        try {
            activity.flush();
        } finally {
            SCHEMA.drop(jdbc);
        }
    }

    @Test void verifyingAnAccountOpensFreeBeforeTheFirstFarm() throws Exception {
        String name = "plan_signup_" + UUID.randomUUID().toString().substring(0, 8);
        String address = name + "@example.test";
        mvc.perform(post("/auth/registrations").with(request -> { request.setRemoteAddr(name); return request; })
                .contentType("application/json").content(json.writeValueAsString(Map.of(
                        "username", name, "email", address, "password", "OnboardingFixture-9!"))))
                .andExpect(status().isAccepted());
        byte[] payload = jdbc.queryForObject("""
                SELECT e.secret_payload FROM email_outbox e JOIN account_registration_drafts d
                    ON d.email_key=e.idempotency_key WHERE d.email=?
                """, byte[].class, address);
        String token = cipher.decrypt(payload).get("actionUrl").split("#token=", 2)[1];
        var verified = data(mvc.perform(post("/auth/registrations/verify")
                .contentType("application/json").content(json.writeValueAsString(Map.of("token", token, "username", name, "password", "OnboardingFixture-9!"))))
                .andExpect(status().isOk()));
        UUID owner = UUID.fromString(verified.path("user").path("id").asString());
        String bearer = "Bearer " + verified.path("token").asString();
        assertThat(owned(new Actor(owner, null, null, bearer))).isZero();
        var first = terms.effectiveAt(owner, Instant.now()).orElseThrow();
        assertThat(first.herdSize()).isEqualTo(50);
        assertThat(first.priceVnd()).isZero();
        assertThat(first.expiresAt()).isNull();
        assertThat(first.snapshot().policy().schemaVersion()).isEqualTo(3);

        mvc.perform(post("/farms").header("Authorization", bearer).header("Idempotency-Key", UUID.randomUUID())
                .contentType("application/json").content("{\"name\":\"First farm\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.farmStatus").value("ACTIVE"));
        assertThat(terms.effectiveAt(owner, Instant.now()).orElseThrow().id()).isEqualTo(first.id());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM owner_free_allocations WHERE owner_user_id=?",
                Integer.class, owner)).isEqualTo(1);
        mvc.perform(get("/account/onboarding").header("Authorization", bearer)).andExpect(status().isNotFound());
    }

    @Test void aFullFreePlanReturnsTheLimitEvenInObserveMode() throws Exception {
        Actor owner = actor("FARM_OWNER");
        create(owner, UUID.randomUUID().toString(), "{\"name\":\"Second free farm\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("FARM_LIMIT_REACHED"))
                .andExpect(jsonPath("$.data.limit").value(1))
                .andExpect(jsonPath("$.data.planName").isNotEmpty());
        assertThat(owned(owner)).isEqualTo(1);
    }

    @Test void aPlanWithTenFarmPlacesCanCreateTheSixthFarm() throws Exception {
        Actor owner = paidOwner(10);
        for (int i = 0; i < 4; i++) additional(owner, "ACTIVE", "ACTIVE");

        create(owner, UUID.randomUUID().toString(), "{\"name\":\"Sixth farm\"}")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.farmStatus").value("ACTIVE"));
        assertThat(owned(owner)).isEqualTo(6);
    }

    @Test void concurrentAddsOnlyFillTheLastAvailablePlace() throws Exception {
        Actor owner = actor("FARM_OWNER");
        jdbc.update("""
                INSERT INTO owner_plan_terms(id,owner_user_id,service_plan_id,herd_size,price_vnd,
                    effective_at,expires_at,policy_snapshot,policy_revision)
                SELECT ?,?,plan_id,cows,1240000,CURRENT_TIMESTAMP-INTERVAL '15 days',CURRENT_TIMESTAMP+INTERVAL '350 days',
                    jsonb_set(policy,'{limits,farms}','2'),revision FROM owner_free_offer
                """, UUID.randomUUID(), owner.user());

        var gate = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> add(gate, owner, "Second farm"));
            var second = workers.submit(() -> add(gate, owner, "Third farm"));
            gate.countDown();
            assertThat(new int[]{first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS)})
                    .containsExactlyInAnyOrder(201, 409);
        }
        assertThat(owned(owner)).isEqualTo(2);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM farms f JOIN farm_memberships m ON f.id=m.farm_id
                WHERE m.user_id=? AND m.farm_role='FARM_OWNER' AND f.status='ACTIVE'
                """, Integer.class, owner.user())).isEqualTo(2);
    }

    private int add(CountDownLatch gate, Actor owner, String name) throws Exception {
        if (!gate.await(10, TimeUnit.SECONDS)) throw new AssertionError("Concurrent requests did not start");
        return create(owner, UUID.randomUUID().toString(), json.writeValueAsString(Map.of("name", name)))
                .andReturn().getResponse().getStatus();
    }
}
