package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementPolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyLimits;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementUsageRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository.OwnerTerm;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.Map;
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
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.farm.existing-worker-invitations-enabled=true",
        "app.subscription.entitlements.mode=ENFORCE"
})
@AutoConfigureMockMvc
@Import(AiMeteredAgentHttpTestDatabase.Readiness.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OwnerWorkerInvitationIntegrationTest extends FarmWorkerProfileTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @Autowired OwnerPlanTermRepository terms;
    @Autowired EntitlementUsageRepository usage;

    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Test
    void workerInvitedToAnotherFarmOfTheSameOwnerDoesNotConsumeASecondSeat() throws Exception {
        Actor owner = owner();
        Actor assigned = worker(owner);
        worker(owner);
        worker(owner);
        Actor unassigned = worker(owner());
        UUID second = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Second owner farm')", second);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",
                UUID.randomUUID(), second, owner.user());
        UUID plan = jdbc.queryForObject("SELECT id FROM service_plans WHERE is_default", UUID.class);
        var policy = new EntitlementPolicy(3, EnumSet.of(Capability.AI_AGENT, Capability.AI_VISION),
                new PolicyLimits(50L, 3L, 20L, 50L, 2L));
        terms.insert(new OwnerTerm(UUID.randomUUID(), owner.user(), plan, 50, BigDecimal.ZERO,
                Instant.now().minus(1, ChronoUnit.DAYS), null, new PolicySnapshot(plan, 1, policy)));

        invite(owner, second, assigned).andExpect(status().isAccepted());
        assertThat(usage.countForOwner(owner.user(), Instant.now(), null).workerSeats()).isEqualTo(3);
        invite(owner, second, unassigned).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUBSCRIPTION_LIMIT_EXCEEDED"));
    }

    private ResultActions invite(Actor owner, UUID farm, Actor worker) throws Exception {
        return mvc.perform(post("/farms/{farm}/worker-invitations", farm)
                .with(request -> { request.setRemoteAddr(owner.user().toString()); return request; })
                .header("Authorization", owner.bearer()).header("X-Farm-Id", farm)
                .header("Idempotency-Key", UUID.randomUUID().toString()).contentType("application/json")
                .content(json.writeValueAsString(Map.of("channel", "CODE", "intent", "JOIN",
                        "username", accountRow(worker.user()).get("username")))));
    }
}
