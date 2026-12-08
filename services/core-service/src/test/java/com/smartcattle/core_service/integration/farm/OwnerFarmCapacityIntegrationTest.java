package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementPolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyLimits;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository.OwnerTerm;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.farm-creation.enabled=true",
        "app.subscription.entitlements.mode=ENFORCE"
})
@AutoConfigureMockMvc
@Import(AiMeteredAgentHttpTestDatabase.Readiness.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OwnerFarmCapacityIntegrationTest extends MultiFarmTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @Autowired OwnerPlanTermRepository terms;

    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Test
    void theFarmCreationEndpointEnforcesTheAccountFarmAllowance() throws Exception {
        Actor owner = actor("FARM_OWNER");
        additional(owner, "ACTIVE", "ACTIVE");
        UUID plan = jdbc.queryForObject("SELECT id FROM service_plans WHERE is_default", UUID.class);
        var policy = new EntitlementPolicy(3, EnumSet.of(Capability.AI_AGENT, Capability.AI_VISION),
                new PolicyLimits(50L, 3L, 20L, 50L, 2L));
        terms.insert(new OwnerTerm(UUID.randomUUID(), owner.user(), plan, 50, BigDecimal.ZERO,
                Instant.now().minus(1, ChronoUnit.DAYS), null, new PolicySnapshot(plan, 1, policy)));

        create(owner, UUID.randomUUID().toString(), "{\"name\":\"Third farm\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FARM_LIMIT_REACHED")).andExpect(jsonPath("$.data.limit").value(2));
        assertThat(owned(owner)).isEqualTo(2);
    }
}
