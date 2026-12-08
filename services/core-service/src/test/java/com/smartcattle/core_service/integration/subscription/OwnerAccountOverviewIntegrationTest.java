package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementPolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyLimits;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository.OwnerTerm;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiPeriod;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.MultiFarmTestFixture;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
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
import org.springframework.test.web.servlet.ResultActions;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"app.subscription.entitlements.mode=OFF", "app.activity.enabled=false"})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OwnerAccountOverviewIntegrationTest extends MultiFarmTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @Autowired OwnerPlanTermRepository terms;

    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Test
    void freeOwnerSeesNoEndDate() throws Exception {
        Actor owner = actor("FARM_OWNER");
        jdbc.update("UPDATE users SET display_name='Chủ trại mẫu' WHERE id=?", owner.user());
        recordTerm(owner, true);

        overview(owner, owner.farm()).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.profile.displayName").value("Chủ trại mẫu"))
                .andExpect(jsonPath("$.data.profile.phone").value(nullValue()))
                .andExpect(jsonPath("$.data.profile.role").value("FARM_OWNER"))
                .andExpect(jsonPath("$.data.isFree").value(true))
                .andExpect(jsonPath("$.data.plan.cows").value(50))
                .andExpect(jsonPath("$.data.plan.endsAt").value(nullValue()))
                .andExpect(jsonPath("$.data.plan.daysLeft").value(nullValue()));
    }

    @Test
    void meterTotalsAreSummedOverFarms() throws Exception {
        Actor owner = actor("FARM_OWNER");
        Actor otherFarm = additional(owner, "ACTIVE", "ACTIVE");
        Actor outsider = actor("FARM_OWNER");
        Actor worker = actor("FIELD_WORKER");
        for (UUID farm : new UUID[] {owner.farm(), otherFarm.farm()}) {
            jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')",
                    UUID.randomUUID(), farm, worker.user());
        }
        recordTerm(owner, false);
        bucket(owner.farm(), "VISION", 22);
        bucket(otherFarm.farm(), "VISION", 16);
        bucket(owner.farm(), "AGENT", 30);
        bucket(otherFarm.farm(), "AGENT", 16);
        bucket(outsider.farm(), "VISION", 50);

        overview(owner, otherFarm.farm()).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.meters", hasSize(5)))
                .andExpect(jsonPath("$.data.meters[?(@.key == 'staff')].used").value(contains(1)))
                .andExpect(jsonPath("$.data.meters[?(@.key == 'scan')].used").value(contains(38)))
                .andExpect(jsonPath("$.data.meters[?(@.key == 'scan')].limit").value(contains(300)))
                .andExpect(jsonPath("$.data.meters[?(@.key == 'bot')].used").value(contains(46)))
                .andExpect(jsonPath("$.data.meters[?(@.key == 'bot')].resets").value(contains("MONTHLY")))
                .andExpect(jsonPath("$.data.farms", hasSize(2)))
                .andExpect(jsonPath("$.data.farms[?(@.id == '" + otherFarm.farm() + "')].scan").value(contains(16)));
    }

    @Test
    void strangerCannotReadOwnersAccount() throws Exception {
        Actor owner = actor("FARM_OWNER");
        Actor stranger = actor("FARM_OWNER");
        overview(stranger, owner.farm()).andExpect(status().isForbidden());
    }

    @Test
    void capabilitiesFollowAccountSnapshotAndRequireTheOwner() throws Exception {
        Actor paid = actor("FARM_OWNER");
        Actor anotherFarm = additional(paid, "ACTIVE", "ACTIVE");
        Actor free = actor("FARM_OWNER");
        recordTerm(paid, false);
        recordTerm(free, true);

        capabilities(paid, anotherFarm.farm()).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fcrReport").value(true)).andExpect(jsonPath("$.data.lotProfit").value(true));
        capabilities(free, free.farm()).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fcrReport").value(false)).andExpect(jsonPath("$.data.lotProfit").value(false));
        capabilities(free, paid.farm()).andExpect(status().isForbidden());
    }

    private ResultActions capabilities(Actor actor, UUID farm) throws Exception {
        return mvc.perform(get("/account/capabilities").header("Authorization", actor.bearer()).header("X-Farm-Id", farm));
    }

    private ResultActions overview(Actor actor, UUID farm) throws Exception {
        return mvc.perform(get("/account/overview").header("Authorization", actor.bearer()).header("X-Farm-Id", farm));
    }

    private void recordTerm(Actor owner, boolean free) {
        UUID plan;
        if (free) {
            plan = jdbc.queryForObject("SELECT id FROM service_plans WHERE is_default", UUID.class);
        } else {
            plan = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO service_plans(id,code,name,price,currency,billing_period_months)
                    VALUES (?,?,'Tiêu chuẩn',490000,'VND',12)
                    """, plan, "OVERVIEW_" + plan);
        }
        int cows = free ? 50 : 200;
        var limits = free ? new PolicyLimits(50L, 3L, 20L, 50L, 1L)
                : new PolicyLimits(200L, 7L, 200L, 300L, 3L);
        var capabilities = EnumSet.of(Capability.AI_AGENT, Capability.AI_VISION);
        if (!free) capabilities.addAll(EnumSet.of(Capability.FCR_REPORT, Capability.LOT_PROFIT));
        var policy = new EntitlementPolicy(3, capabilities, limits);
        Instant now = Instant.now();
        terms.insert(new OwnerTerm(UUID.randomUUID(), owner.user(), plan, cows,
                BigDecimal.valueOf(free ? 0 : 3_490_000), now.minus(12, ChronoUnit.DAYS),
                free ? null : now.plus(353, ChronoUnit.DAYS), new PolicySnapshot(plan, 1, policy)));
    }

    private void bucket(UUID farm, String meter, long used) {
        AiPeriod period = AiPeriod.at(Instant.now());
        jdbc.update("""
                INSERT INTO farm_ai_usage_buckets(farm_id,meter,period_start,period_end,used)
                VALUES (?,?,?,?,?)
                """, farm, meter, Timestamp.from(period.start()), Timestamp.from(period.end()), used);
    }
}
