package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyLimits;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.testsupport.database.DedicatedTestDatabase;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {
        "spring.flyway.default-schema=plan_formula_verify",
        "spring.jpa.properties.hibernate.default_schema=plan_formula_verify",
        "spring.datasource.hikari.schema=plan_formula_verify"
})
@Transactional
class LegacyPlanPolicyCodecIntegrationTest {
    // The v1 policy used by PlanPolicyAdminIntegrationTest, persisted in the isolated test database.
    private static final String V1 = """
            {"schemaVersion":1,"capabilities":["AI_AGENT"],"limits":{"activeCattle":0,"workerSeats":null}}
            """;
    // An active catalog policy read from the development database.
    private static final String V2 = """
            {"schemaVersion":2,"capabilities":["AI_AGENT","AI_VISION"],"limits":{"activeCattle":300,"workerSeats":20,"aiAgentMonthly":500,"aiVisionMonthly":500}}
            """;

    @Autowired JdbcTemplate jdbc;
    @Autowired EntitlementPolicyCodec codec;

    @DynamicPropertySource
    static void testDatabase(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DedicatedTestDatabase::requireConfiguredTarget);
    }

    @Test
    void persistedV1KeepsItsValuesAndExactEncoding() {
        var policy = codec.decode(persisted(V1));
        assertThat(policy.schemaVersion()).isEqualTo(1);
        assertThat(policy.capabilities()).containsExactly(Capability.AI_AGENT);
        assertThat(policy.limits()).isEqualTo(new PolicyLimits(0L, null));
        assertThat(codec.encode(policy)).isEqualTo(V1.strip());
    }

    @Test
    void persistedV2KeepsItsValuesAndExactEncoding() {
        var policy = codec.decode(persisted(V2));
        assertThat(policy.schemaVersion()).isEqualTo(2);
        assertThat(policy.capabilities()).containsExactlyInAnyOrder(Capability.AI_AGENT, Capability.AI_VISION);
        assertThat(policy.limits()).isEqualTo(new PolicyLimits(300L, 20L, 500L, 500L));
        assertThat(codec.encode(policy)).isEqualTo(V2.strip());
    }

    @Test
    void legacyPoliciesStillRejectUnknownLimits() {
        for (String policy : new String[] {V1, V2}) {
            String stored = persisted(policy);
            for (String key : new String[] {"unknown", "farms"}) {
                String extraLimit = stored.replace("\"limits\": {", "\"limits\": {\"" + key + "\": 3,");
                assertThat(extraLimit).isNotEqualTo(stored);
                assertThatThrownBy(() -> codec.decode(extraLimit)).isInstanceOfSatisfying(AppException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
            }
        }
    }

    private String persisted(String policy) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO service_plans(id, code, name, price, status, entitlement_policy, entitlement_policy_revision)
                VALUES (?, ?, 'Codec fixture', 0, 'DISABLED', ?::jsonb, 1)
                """, id, "CODEC_" + id, policy);
        return jdbc.queryForObject("SELECT entitlement_policy::text FROM service_plans WHERE id=?", String.class, id);
    }
}
