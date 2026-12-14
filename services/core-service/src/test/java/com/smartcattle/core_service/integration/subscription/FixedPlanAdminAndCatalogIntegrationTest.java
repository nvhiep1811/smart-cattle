package com.smartcattle.core_service.integration.subscription;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.testsupport.database.DedicatedTestDatabase;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T01 & T02 integration tests for fixed monthly/yearly pricing administration,
 * public catalog visibility (no draft leaks, Free non-purchasable), independent M/Y updates,
 * optimistic concurrency (409), and global shared operational caps administration.
 */
@SpringBootTest(properties = {
        "spring.flyway.default-schema=fixed_plan_admin_verify",
        "spring.jpa.properties.hibernate.default_schema=fixed_plan_admin_verify",
        "spring.datasource.hikari.schema=fixed_plan_admin_verify"
})
@AutoConfigureMockMvc
@Transactional
class FixedPlanAdminAndCatalogIntegrationTest {
    private static final String ADMIN_PLANS = "/admin/service-plans";
    private static final String SHARED_CAPS = "/admin/subscription-shared-caps";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;

    @DynamicPropertySource
    static void testDatabase(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DedicatedTestDatabase::requireConfiguredTarget);
    }

    @Test
    void adminConfiguresAndPublishesFixedStandardAndProPlansWithoutLeakingDrafts() throws Exception {
        String admin = authorization(true);

        // 1. Preview Standard 199k / 1.990k -> 16.67% savings, payTenMonths = true
        mvc.perform(post(ADMIN_PLANS + "/fixed-pricing/preview")
                        .header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "monthlyPriceVnd": 199000,
                                  "yearlyPriceVnd": 1990000,
                                  "policy": {
                                    "scanOn": true, "aiVisionWindowLimit": 200,
                                    "botOn": true, "aiAgentWindowLimit": 50,
                                    "aiWindowHours": 5, "fcrReport": true,
                                    "lotProfit": true, "prioritySupport": false
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.savings.twelveMonthRetailVnd").value(2388000))
                .andExpect(jsonPath("$.data.savings.monthlyEquivalentRoundedVnd").value(165833))
                .andExpect(jsonPath("$.data.savings.yearlySavingsVnd").value(398000))
                .andExpect(jsonPath("$.data.savings.monthlySavingsRoundedVnd").value(33167))
                .andExpect(jsonPath("$.data.savings.savingsPercentRounded").value(16.67))
                .andExpect(jsonPath("$.data.savings.payTenMonths").value(true))
                .andExpect(jsonPath("$.data.savings.warnNoSavings").value(false));

        // 2. Preview Y >= 12M warns admin and hides savings
        mvc.perform(post(ADMIN_PLANS + "/fixed-pricing/preview")
                        .header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "monthlyPriceVnd": 200000,
                                  "yearlyPriceVnd": 2500000,
                                  "policy": {
                                    "scanOn": true, "aiVisionWindowLimit": 200,
                                    "botOn": true, "aiAgentWindowLimit": 50,
                                    "aiWindowHours": 5, "fcrReport": true,
                                    "lotProfit": true, "prioritySupport": false
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.savings.hasSavings").value(false))
                .andExpect(jsonPath("$.data.savings.warnNoSavings").value(true))
                .andExpect(jsonPath("$.data.savings.savingsPercentRounded").isEmpty());

        // 3. Create Standard draft, configure monthly ACTIVE + yearly DRAFT -> draft yearly must NOT leak!
        var createdStd = mvc.perform(post(ADMIN_PLANS)
                        .header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"FIXED_STD_TEST\",\"name\":\"Tiêu chuẩn\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        UUID stdId = UUID.fromString(json.readTree(createdStd.getResponse().getContentAsString())
                .path("data").path("plan").path("id").asText());

        mvc.perform(put(ADMIN_PLANS + "/" + stdId + "/fixed-pricing")
                        .header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedRevision": 0,
                                  "tierRank": 1,
                                  "switchToFixedModel": true,
                                  "monthly": { "priceVnd": 199000, "status": "ACTIVE" },
                                  "yearly": { "priceVnd": 1990000, "status": "DRAFT" },
                                  "policy": {
                                    "scanOn": true, "aiVisionWindowLimit": 200,
                                    "botOn": true, "aiAgentWindowLimit": 50,
                                    "aiWindowHours": 5, "fcrReport": true,
                                    "lotProfit": true, "prioritySupport": false
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fixedConfig.pricingModel").value("FIXED_PERIOD"))
                .andExpect(jsonPath("$.data.fixedConfig.fixedPolicyRevision").value(1))
                .andExpect(jsonPath("$.data.fixedConfig.monthly.priceVnd").value(199000))
                .andExpect(jsonPath("$.data.fixedConfig.yearly.status").value("DRAFT"));

        // Draft plan itself must NOT appear in public /service-plans before publication
        mvc.perform(get("/service-plans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.code == 'FIXED_STD_TEST')]").isEmpty());

        // Publish plan -> only ACTIVE monthly period appears, DRAFT yearly stays hidden!
        mvc.perform(patch(ADMIN_PLANS + "/" + stdId + "/status")
                        .header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":0,\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk());

        mvc.perform(get("/service-plans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.code == 'FIXED_STD_TEST')].pricingModel").value("FIXED_PERIOD"))
                .andExpect(jsonPath("$.data[?(@.code == 'FIXED_STD_TEST')].purchasable").value(true))
                .andExpect(jsonPath("$.data[?(@.code == 'FIXED_STD_TEST')].billingPeriods.length()").value(1))
                .andExpect(jsonPath("$.data[?(@.code == 'FIXED_STD_TEST')].billingPeriods[0].billingPeriodMonths").value(1))
                .andExpect(jsonPath("$.data[?(@.code == 'FIXED_STD_TEST')].billingPeriods[0].priceVnd").value(199000));

        // 4. Independent update: activate yearly without re-sending monthly -> monthly stays 199000 untouched!
        mvc.perform(put(ADMIN_PLANS + "/" + stdId + "/fixed-pricing")
                        .header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedRevision": 1,
                                  "tierRank": 1,
                                  "yearly": { "priceVnd": 1990000, "status": "ACTIVE" },
                                  "policy": {
                                    "scanOn": true, "aiVisionWindowLimit": 200,
                                    "botOn": true, "aiAgentWindowLimit": 50,
                                    "aiWindowHours": 5, "fcrReport": true,
                                    "lotProfit": true, "prioritySupport": false
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fixedConfig.fixedPolicyRevision").value(2))
                .andExpect(jsonPath("$.data.fixedConfig.monthly.priceVnd").value(199000))
                .andExpect(jsonPath("$.data.fixedConfig.yearly.status").value("ACTIVE"));

        // Stale revision -> 409 CONFLICT
        mvc.perform(put(ADMIN_PLANS + "/" + stdId + "/fixed-pricing")
                        .header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedRevision": 1,
                                  "tierRank": 1,
                                  "monthly": { "priceVnd": 210000, "status": "ACTIVE" },
                                  "policy": {
                                    "scanOn": true, "aiVisionWindowLimit": 200,
                                    "botOn": true, "aiAgentWindowLimit": 50,
                                    "aiWindowHours": 5, "fcrReport": true,
                                    "lotProfit": true, "prioritySupport": false
                                  }
                                }
                                """))
                .andExpect(status().isConflict());

        // Public catalog now shows both monthly and yearly + exact 16.67% savings
        mvc.perform(get("/service-plans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.code == 'FIXED_STD_TEST')].billingPeriods.length()").value(2))
                .andExpect(jsonPath("$.data[?(@.code == 'FIXED_STD_TEST')].savings.savingsPercentRounded").value(16.67))
                .andExpect(jsonPath("$.data[?(@.code == 'FIXED_STD_TEST')].savings.payTenMonths").value(true));

        // Audit rows recorded
        int audits = jdbc.queryForObject(
                "SELECT count(*) FROM service_plan_audit_logs WHERE plan_id = ? AND action = 'UPDATE_FIXED_PRICING'",
                Integer.class, stdId);
        assertThat(audits).isEqualTo(2);
    }

    @Test
    void freeFixedPlanIsNeverPurchasableAndSharedCapsEnforceOptimisticConcurrencyAndAudit() throws Exception {
        String admin = authorization(true);
        String nonAdmin = authorization(false);

        // Switch default Free plan to FIXED_PERIOD -> Free must report purchasable = false
        UUID freeId = jdbc.queryForObject("SELECT id FROM service_plans WHERE is_default", UUID.class);
        mvc.perform(put(ADMIN_PLANS + "/" + freeId + "/fixed-pricing")
                        .header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedRevision": 1,
                                  "tierRank": 0,
                                  "switchToFixedModel": true,
                                  "monthly": { "priceVnd": 0, "status": "ACTIVE" },
                                  "yearly": { "priceVnd": 0, "status": "ACTIVE" },
                                  "policy": {
                                    "scanOn": true, "aiVisionWindowLimit": 20,
                                    "botOn": true, "aiAgentWindowLimit": 10,
                                    "aiWindowHours": 5, "fcrReport": false,
                                    "lotProfit": false, "prioritySupport": false
                                  }
                                }
                                """))
                .andExpect(status().isOk());

        mvc.perform(get("/service-plans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.defaultPlan == true)].purchasable").value(false))
                .andExpect(jsonPath("$.data[?(@.defaultPlan == true)].fixedPolicy.aiVisionWindowLimit").value(20))
                .andExpect(jsonPath("$.data[?(@.defaultPlan == true)].fixedPolicy.aiAgentWindowLimit").value(10));

        // Non-SUPER_ADMIN cannot read or update shared caps
        mvc.perform(get(SHARED_CAPS).header("Authorization", nonAdmin))
                .andExpect(status().isForbidden());

        // Read initial shared caps (1000 / 10 / 100 / 5h)
        mvc.perform(get(SHARED_CAPS).header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.activeCattleCap").value(1000))
                .andExpect(jsonPath("$.data.farmsCap").value(10))
                .andExpect(jsonPath("$.data.workerSeatsCap").value(100))
                .andExpect(jsonPath("$.data.aiWindowHours").value(5))
                .andExpect(jsonPath("$.data.revision").value(1));

        // Update shared caps -> bumps revision to 2 and writes audit log
        mvc.perform(put(SHARED_CAPS)
                        .header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedRevision": 1,
                                  "activeCattleCap": 1200,
                                  "farmsCap": 12,
                                  "workerSeatsCap": 120,
                                  "aiWindowHours": 6
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.activeCattleCap").value(1200))
                .andExpect(jsonPath("$.data.revision").value(2));

        // Stale revision -> 409 CONFLICT
        mvc.perform(put(SHARED_CAPS)
                        .header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedRevision": 1,
                                  "activeCattleCap": 900,
                                  "farmsCap": 10,
                                  "workerSeatsCap": 100,
                                  "aiWindowHours": 5
                                }
                                """))
                .andExpect(status().isConflict());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_shared_cap_audit_logs", Integer.class))
                .isEqualTo(1);
    }

    private String authorization(boolean superAdmin) {
        User user = User.builder()
                .username((superAdmin ? "sa_" : "user_") + UUID.randomUUID())
                .email(UUID.randomUUID() + "@example.test")
                .password("fixture")
                .displayName(superAdmin ? "Super Admin" : "Owner")
                .platformRole(superAdmin ? PlatformRole.SUPER_ADMIN : null)
                .enabled(true)
                .build();
        return "Bearer " + tokens.generateToken(users.saveAndFlush(user));
    }
}
