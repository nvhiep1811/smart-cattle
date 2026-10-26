package com.smartcattle.core_service.testsupport.subscription;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Explicit synthetic policies for tests, not production commercial defaults. */
public final class EntitlementTestFixtures {
    private EntitlementTestFixtures() {}

    public static void configure(JdbcTemplate jdbc, UUID plan) {
        jdbc.update("""
                UPDATE service_plans SET entitlement_policy=
                    '{"schemaVersion":2,"capabilities":["AI_AGENT","AI_VISION"],
                      "limits":{"activeCattle":50,"workerSeats":10,"aiAgentMonthly":31,"aiVisionMonthly":7}}'::jsonb,
                    entitlement_policy_revision=1 WHERE id=?
                """, plan);
    }

    public static void cleanTerms(JdbcTemplate jdbc, UUID farm) {
        jdbc.update("DELETE FROM farm_entitlement_terms WHERE farm_id=?", farm);
    }
}
