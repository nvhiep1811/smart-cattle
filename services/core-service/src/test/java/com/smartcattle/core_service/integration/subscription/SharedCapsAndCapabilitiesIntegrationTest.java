package com.smartcattle.core_service.integration.subscription;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capacity;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementPolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyLimits;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementResolver;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository.OwnerTerm;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import com.smartcattle.core_service.domain.subscription.usage.AiQuotaResolver;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiMeter;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.MultiFarmTestFixture;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P2 integration tests covering T10 (decoupled shared operational caps), T11 (unique worker seats across farms),
 * T14 (v4 Free cutover, capabilities gating, no cross-resource or VISION=0 penalty), and T25 (server-derived SUPPORT_PRIORITY).
 */
@SpringBootTest(properties = {
        "app.farm-creation.enabled=true",
        "app.subscription.entitlements.mode=ENFORCE",
        "app.subscription.fixed-free-cutover.enabled=true",
        "app.activity.enabled=false"
})
@AutoConfigureMockMvc
@Import(AiMeteredAgentHttpTestDatabase.Readiness.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SharedCapsAndCapabilitiesIntegrationTest extends MultiFarmTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();

    @Autowired OwnerPlanTermRepository terms;
    @Autowired EntitlementResolver resolver;
    @Autowired SubscriptionFeatureGuard guard;
    @Autowired AiQuotaResolver aiQuota;
    @Autowired TransactionTemplate tx;
    @Autowired UserRepository users;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper json;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        SCHEMA.bind(registry);
    }

    @AfterAll
    static void cleanup(@Autowired JdbcTemplate jdbc) {
        SCHEMA.drop(jdbc);
    }

    @Test
    void t10AndT11_sharedCapsAreDecoupledPerResourceAndNeverBlockOtherResourcesOrZeroVision() throws Exception {
        // Set small shared caps for fast deterministic boundary testing: 2 cattle, 2 farms, 1 worker seat.
        jdbc.update("UPDATE subscription_shared_caps SET active_cattle_cap = 2, farms_cap = 2, worker_seats_cap = 1");
        try {
            Actor owner = actor("FARM_OWNER");
            UUID secondFarm = additional(owner, "ACTIVE", "ACTIVE").farm();

            // Free v4 cutover applies automatically when no paid term exists
            var effective = resolver.resolve(owner.farm(), Instant.now());
            assertThat(effective.snapshot().policy().schemaVersion()).isEqualTo(4);

            // Seed 3 active cattle (OVER the 2-cattle cap!)
            UUID c1 = insertCattle(owner.farm(), owner.user(), "C-001");
            insertCattle(owner.farm(), owner.user(), "C-002");
            insertCattle(secondFarm, owner.user(), "C-003");

            // Cattle cap is exceeded -> adding 1 more cattle MUST be blocked
            assertThatThrownBy(() -> tx.executeWithoutResult(
                    s -> guard.requireIncrease(owner.farm(), Capacity.ACTIVE_CATTLE, 1)))
                    .isInstanceOfSatisfying(AppException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SUBSCRIPTION_LIMIT_EXCEEDED));

            // CRITICAL T10/T14: Being over cattle cap MUST NOT block worker seat increase or zero out VISION quota!
            assertThatCode(() -> tx.executeWithoutResult(
                    s -> guard.requireIncrease(owner.farm(), Capacity.WORKER_SEATS, 1)))
                    .doesNotThrowAnyException();
            var visionQuota = aiQuota.resolve(owner.farm(), AiMeter.VISION, Instant.now());
            assertThat(visionQuota.limit()).isEqualTo(20L);

            // T10: Farm cap is 2 (already has 2 farms) -> creating a 3rd farm is blocked with shared cap limit=2
            create(owner, UUID.randomUUID().toString(), "{\"name\":\"Third farm\"}")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("FARM_LIMIT_REACHED"))
                    .andExpect(jsonPath("$.data.limit").value(2));

            // T10: Exiting 2 cattle brings active cattle from 3 -> 1, so adding 1 cattle succeeds again
            jdbc.update("UPDATE cattle SET status = 'SOLD' WHERE id = ?", c1);
            jdbc.update("UPDATE cattle SET status = 'SOLD' WHERE farm_id = ? AND code = 'C-002'", owner.farm());
            assertThatCode(() -> tx.executeWithoutResult(
                    s -> guard.requireIncrease(owner.farm(), Capacity.ACTIVE_CATTLE, 1)))
                    .doesNotThrowAnyException();
        } finally {
            jdbc.update("UPDATE subscription_shared_caps SET active_cattle_cap = 1000, farms_cap = 10, worker_seats_cap = 100");
        }
    }

    @Test
    void t14_freeCutoverDeniesFcrAndLotProfitWhileStandardAndProAllowCapabilities() throws Exception {
        Actor freeOwner = actor("FARM_OWNER");
        Actor stdOwner = actor("FARM_OWNER");
        Actor proOwner = actor("FARM_OWNER");

        UUID freePlan = jdbc.queryForObject("SELECT id FROM service_plans WHERE is_default", UUID.class);
        UUID stdPlan = insertFixedPlan("P2_STD_" + UUID.randomUUID().toString().substring(0, 6));
        UUID proPlan = insertFixedPlan("P2_PRO_" + UUID.randomUUID().toString().substring(0, 6));

        // Legacy v3 Free term on freeOwner -> High 01 cutover transparently upgrades effective access to v4 Free
        var legacyFreeV3 = new EntitlementPolicy(3, EnumSet.of(Capability.AI_AGENT, Capability.AI_VISION),
                new PolicyLimits(50L, 3L, 20L, 50L, 1L));
        terms.insert(new OwnerTerm(UUID.randomUUID(), freeOwner.user(), freePlan, 50, BigDecimal.ZERO,
                Instant.now().minus(10, ChronoUnit.DAYS), null, new PolicySnapshot(freePlan, 1, legacyFreeV3)));

        var stdPolicy = new EntitlementPolicy(4,
                EnumSet.of(Capability.AI_AGENT, Capability.AI_VISION, Capability.FCR_REPORT, Capability.LOT_PROFIT),
                PolicyLimits.windowLimits(50L, 200L, 5));
        terms.insert(new OwnerTerm(UUID.randomUUID(), stdOwner.user(), stdPlan, null, new BigDecimal("199000"),
                Instant.now().minus(1, ChronoUnit.DAYS), Instant.now().plus(30, ChronoUnit.DAYS),
                new PolicySnapshot(stdPlan, 1, stdPolicy)));

        var proPolicy = new EntitlementPolicy(4,
                EnumSet.of(Capability.AI_AGENT, Capability.AI_VISION, Capability.FCR_REPORT,
                        Capability.LOT_PROFIT, Capability.SUPPORT_PRIORITY),
                PolicyLimits.windowLimits(200L, 1000L, 5));
        terms.insert(new OwnerTerm(UUID.randomUUID(), proOwner.user(), proPlan, null, new BigDecimal("399000"),
                Instant.now().minus(1, ChronoUnit.DAYS), Instant.now().plus(30, ChronoUnit.DAYS),
                new PolicySnapshot(proPlan, 1, proPolicy)));

        // Free cutover: schemaVersion 4, FCR & LOT_PROFIT denied, SUPPORT_PRIORITY denied
        assertThat(resolver.resolve(freeOwner.farm(), Instant.now()).snapshot().policy().schemaVersion()).isEqualTo(4);
        assertThatThrownBy(() -> guard.requireCapability(freeOwner.farm(), Capability.FCR_REPORT))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.FEATURE_NOT_INCLUDED));
        assertThatThrownBy(() -> guard.requireCapability(freeOwner.farm(), Capability.LOT_PROFIT))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.FEATURE_NOT_INCLUDED));

        // Standard: FCR & LOT_PROFIT allowed, SUPPORT_PRIORITY denied
        assertThatCode(() -> guard.requireCapability(stdOwner.farm(), Capability.FCR_REPORT)).doesNotThrowAnyException();
        assertThatCode(() -> guard.requireCapability(stdOwner.farm(), Capability.LOT_PROFIT)).doesNotThrowAnyException();
        assertThatThrownBy(() -> guard.requireCapability(stdOwner.farm(), Capability.SUPPORT_PRIORITY))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.FEATURE_NOT_INCLUDED));

        // Pro: all allowed + /account/capabilities reports supportPriority=true
        assertThatCode(() -> guard.requireCapability(proOwner.farm(), Capability.SUPPORT_PRIORITY)).doesNotThrowAnyException();
        mvc.perform(get("/account/capabilities")
                        .header("Authorization", proOwner.bearer())
                        .header("X-Farm-Id", proOwner.farm()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fcrReport").value(true))
                .andExpect(jsonPath("$.data.lotProfit").value(true))
                .andExpect(jsonPath("$.data.supportPriority").value(true));

        mvc.perform(get("/account/capabilities")
                        .header("Authorization", freeOwner.bearer())
                        .header("X-Farm-Id", freeOwner.farm()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fcrReport").value(false))
                .andExpect(jsonPath("$.data.lotProfit").value(false))
                .andExpect(jsonPath("$.data.supportPriority").value(false));
    }

    @Test
    void t25_supportPriorityIsServerDerivedCannotBeSpoofedAndOrdersAdminQueue() throws Exception {
        Actor proOwner = actor("FARM_OWNER");
        Actor freeOwner = actor("FARM_OWNER");

        UUID proPlan = insertFixedPlan("P2_PRO_SUP_" + UUID.randomUUID().toString().substring(0, 6));
        UUID proTermId = UUID.randomUUID();
        var proPolicy = new EntitlementPolicy(4,
                EnumSet.of(Capability.AI_AGENT, Capability.AI_VISION, Capability.FCR_REPORT,
                        Capability.LOT_PROFIT, Capability.SUPPORT_PRIORITY),
                PolicyLimits.windowLimits(200L, 1000L, 5));
        terms.insert(new OwnerTerm(proTermId, proOwner.user(), proPlan, null, new BigDecimal("399000"),
                Instant.now().minus(1, ChronoUnit.DAYS), Instant.now().plus(30, ChronoUnit.DAYS),
                new PolicySnapshot(proPlan, 1, proPolicy)));

        // 1. Pro owner creates a NORMAL ticket -> server marks planPriority = true
        var proTicketRes = mvc.perform(post("/support-tickets")
                        .header("Authorization", proOwner.bearer())
                        .header("X-Farm-Id", proOwner.farm())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Pro ticket","content":"Need help with farm setup","category":"TECHNICAL","priority":"NORMAL"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.planPriority").value(true))
                .andReturn();
        String proTicketId = json.readTree(proTicketRes.getResponse().getContentAsString())
                .path("data").path("id").asText();

        // 2. Free owner creates a HIGH ticket and attempts to spoof planPriority=true -> server sets planPriority = false
        var freeTicketRes = mvc.perform(post("/support-tickets")
                        .header("Authorization", freeOwner.bearer())
                        .header("X-Farm-Id", freeOwner.farm())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Free urgent spoof","content":"Urgent request","category":"TECHNICAL","priority":"HIGH","planPriority":true}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.planPriority").value(false))
                .andReturn();
        String freeTicketId = json.readTree(freeTicketRes.getResponse().getContentAsString())
                .path("data").path("id").asText();

        // 3. Super Admin queue puts Pro owner's open priority ticket BEFORE Free owner's newer ticket
        String adminToken = superAdminBearer();
        var adminQueue = mvc.perform(get("/admin/support-tickets")
                        .header("Authorization", adminToken)
                        .param("status", "OPEN")
                        .param("size", "20"))
                .andExpect(status().isOk())
                .andReturn();
        var items = json.readTree(adminQueue.getResponse().getContentAsString()).path("data").path("items");
        int proIdx = -1, freeIdx = -1;
        for (int i = 0; i < items.size(); i++) {
            String id = items.get(i).path("id").asText();
            if (proTicketId.equals(id)) proIdx = i;
            if (freeTicketId.equals(id)) freeIdx = i;
        }
        assertThat(proIdx).isGreaterThanOrEqualTo(0);
        assertThat(freeIdx).isGreaterThan(proIdx);

        // 4. Pro downgrades (term expired beyond grace) -> planPriority drops to false
        jdbc.update("UPDATE owner_plan_terms SET effective_at = ?, expires_at = ? WHERE id = ?",
                java.sql.Timestamp.from(Instant.now().minus(40, ChronoUnit.DAYS)),
                java.sql.Timestamp.from(Instant.now().minus(10, ChronoUnit.DAYS)),
                proTermId);
        mvc.perform(get("/support-tickets/{id}", proTicketId)
                        .header("Authorization", proOwner.bearer())
                        .header("X-Farm-Id", proOwner.farm()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.planPriority").value(false));
    }

    private UUID insertCattle(UUID farmId, UUID creatorId, String code) {
        UUID id = UUID.randomUUID();
        tx.executeWithoutResult(status -> {
            jdbc.update("""
                    INSERT INTO cattle(id, farm_id, code, breed, sex, estimated_age_months, status)
                    VALUES (?, ?, ?, 'BBB', 'FEMALE', 12, 'ACTIVE')
                    """, id, farmId, code);
            jdbc.update("""
                    INSERT INTO cattle_intake_records(id, farm_id, cattle_id, source, entry_date, purchase_price,
                        initial_weight_kg, initial_health_status, created_by)
                    VALUES (?, ?, ?, 'Purchased', '2026-01-01', 100, 200, 'HEALTHY', ?)
                    """, UUID.randomUUID(), farmId, id, creatorId);
        });
        return id;
    }

    private UUID insertFixedPlan(String code) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO service_plans(id, code, name, price, currency, billing_period_months, status, pricing_model)
                VALUES (?, ?, ?, 199000, 'VND', 1, 'ACTIVE', 'FIXED_PERIOD')
                """, id, code, code);
        return id;
    }

    private String superAdminBearer() {
        User admin = users.saveAndFlush(User.builder()
                .username("sa_" + UUID.randomUUID())
                .email(UUID.randomUUID() + "@example.test")
                .password("fixture")
                .displayName("Super Admin")
                .platformRole(PlatformRole.SUPER_ADMIN)
                .enabled(true)
                .build());
        return "Bearer " + jwt.generateToken(admin);
    }
}
