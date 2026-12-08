package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementPolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyLimits;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository.OwnerTerm;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.MultiFarmTestFixture;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"app.subscription.entitlements.mode=OFF", "app.activity.enabled=false"})
@AutoConfigureMockMvc
@Import(PlanPurchaseQuoteIntegrationTest.FixedClock.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PlanPurchaseQuoteIntegrationTest extends MultiFarmTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final Instant NOW = Instant.parse("2026-12-08T00:00:00Z");
    private static final String STANDARD = """
            {"baseFeeVnd":490000,"perCowVnd":15000,"freeCows":0,"staffBase":3,"staffPerStep":1,"farms":3,
             "scanOn":true,"scanBase":0,"scanPerCow":1.5,"botOn":true,"botBase":0,"botPerCow":1,
             "fcrReport":true,"lotProfit":true,"stepCows":50}
            """;
    private static final String BASIC = """
            {"baseFeeVnd":0,"perCowVnd":10000,"freeCows":50,"staffBase":2,"staffPerStep":1,"farms":1,
             "scanOn":true,"scanBase":0,"scanPerCow":1,"botOn":true,"botBase":0,"botPerCow":0.4,
             "fcrReport":false,"lotProfit":false,"stepCows":50}
            """;

    @Autowired OwnerPlanTermRepository terms;
    private Actor owner;
    private UUID standard;
    private UUID basic;

    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @BeforeEach
    void fixtures() {
        owner = actor("FARM_OWNER");
        standard = plan("Tiêu chuẩn", 490_000, STANDARD);
        basic = plan("Cơ bản", 0, BASIC);
    }

    @Test
    void upgradeChargesTheDifferenceByRemainingDays() throws Exception {
        Instant end = standardTerm();

        quote(owner, standard, 250).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.operation").value("UPGRADE"))
                .andExpect(jsonPath("$.data.quote.priceVnd").value(4_240_000))
                .andExpect(jsonPath("$.data.quote.staffSeats").value(8))
                .andExpect(jsonPath("$.data.quote.aiVisionMonthly").value(375))
                .andExpect(jsonPath("$.data.quote.aiAgentMonthly").value(250))
                .andExpect(jsonPath("$.data.payableVnd").value(725_342))
                .andExpect(jsonPath("$.data.daysLeft").value(353))
                .andExpect(jsonPath("$.data.endsAt").value(end.toString()));
    }

    @Test
    void downgradeIsAppliedAtRenewalAndNeverBelowUsage() throws Exception {
        Instant end = standardTerm();
        quote(owner, basic, 200).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.operation").value("DOWNGRADE"))
                .andExpect(jsonPath("$.data.payableVnd").value(0))
                .andExpect(jsonPath("$.data.appliesAt").value(end.toString()));

        additional(owner, "ACTIVE", "ACTIVE");
        quote(owner, basic, 200).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.planId").isString());
    }

    @Test
    void rejectsAnInvalidPurchaseStepAndLimit() throws Exception {
        quote(owner, standard, 125).andExpect(status().isBadRequest()).andExpect(jsonPath("$.data.cows").isString());
        quote(owner, standard, 1050).andExpect(status().isBadRequest()).andExpect(jsonPath("$.data.cows").isString());
    }

    @Test
    void cannotBuyBelowCurrentHerdAcrossFarms() throws Exception {
        Actor second = additional(owner, "ACTIVE", "ACTIVE");
        var tx = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
        LocalDate today = LocalDate.ofInstant(NOW, ZoneOffset.UTC);
        tx.executeWithoutResult(status -> {
            for (UUID farm : new UUID[] {owner.farm(), second.farm()}) {
                UUID cow = UUID.randomUUID();
                jdbc.update("""
                        INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date,status)
                        VALUES (?,?,?,'Brahman','MALE',?,'ACTIVE')
                        """, cow, farm, cow.toString(), today.minusYears(2));
                jdbc.update("""
                        INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,
                            initial_weight_kg,initial_health_status,created_by)
                        VALUES (?,?,?,'Test intake',?,0,100,'Healthy',?)
                        """, UUID.randomUUID(), farm, cow, today, owner.user());
            }
        });

        quote(owner, basic, 1).andExpect(status().isBadRequest()).andExpect(jsonPath("$.data.cows").isString());
    }

    @Test
    void freePlanUpgradeChargesAFullYearFromToday() throws Exception {
        quote(owner, standard, 200).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.operation").value("NEW"))
                .andExpect(jsonPath("$.data.payableVnd").value(3_490_000))
                .andExpect(jsonPath("$.data.endsAt").value("2027-12-08T00:00:00Z"));
    }

    @Test
    void renewalQuoteDoesNotChangeAnyData() throws Exception {
        Instant end = standardTerm();
        var before = jdbc.queryForList("SELECT * FROM owner_plan_terms WHERE owner_user_id=?", owner.user());

        quote(owner, standard, 200).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.operation").value("RENEW"))
                .andExpect(jsonPath("$.data.appliesAt").value(end.toString()))
                .andExpect(jsonPath("$.data.payableVnd").value(3_490_000));

        assertThat(jdbc.queryForList("SELECT * FROM owner_plan_terms WHERE owner_user_id=?", owner.user())).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_orders WHERE farm_id=?", Long.class, owner.farm()))
                .isZero();
    }

    @Test
    void rejectsAnotherOwnersFarm() throws Exception {
        Actor stranger = actor("FARM_OWNER");
        request(stranger.bearer(), owner.farm(), standard, 200).andExpect(status().isForbidden());
    }

    private ResultActions quote(Actor actor, UUID plan, int cows) throws Exception {
        return request(actor.bearer(), actor.farm(), plan, cows);
    }

    private ResultActions request(String bearer, UUID farm, UUID plan, int cows) throws Exception {
        return mvc.perform(post("/subscription/quote").header("Authorization", bearer).header("X-Farm-Id", farm)
                .contentType("application/json").content("{\"planId\":\"" + plan + "\",\"cows\":" + cows + "}"));
    }

    private UUID plan(String name, long price, String formula) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,formula,formula_revision)
                VALUES (?,?,?,?,'VND',12,?::jsonb,1)
                """, id, "QUOTE_" + id, name, price, formula);
        return id;
    }

    private Instant standardTerm() {
        Instant end = NOW.plus(353, ChronoUnit.DAYS);
        var policy = new EntitlementPolicy(3, EnumSet.allOf(Capability.class),
                new PolicyLimits(200L, 7L, 200L, 300L, 3L));
        terms.insert(new OwnerTerm(UUID.randomUUID(), owner.user(), standard, 200, BigDecimal.valueOf(3_490_000),
                end.minus(365, ChronoUnit.DAYS), end, new PolicySnapshot(standard, 1, policy)));
        return end;
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClock {
        @Bean @Primary Clock quoteClock() { return Clock.fixed(NOW, ZoneOffset.UTC); }
    }
}
