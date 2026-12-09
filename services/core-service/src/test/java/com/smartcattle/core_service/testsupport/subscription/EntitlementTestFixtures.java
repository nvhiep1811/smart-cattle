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
        jdbc.update("""
                DELETE FROM owner_plan_terms WHERE owner_user_id IN (
                    SELECT user_id FROM farm_memberships WHERE farm_id=? AND farm_role='FARM_OWNER')
                """, farm);
    }

    public static void setFreeAccountPolicy(JdbcTemplate jdbc, UUID owner, String policy) {
        int updated = jdbc.update("""
                WITH parsed AS (SELECT ?::jsonb AS value)
                UPDATE owner_plan_terms t SET policy_snapshot=jsonb_set(
                    jsonb_set(value,'{schemaVersion}','3'),'{limits,farms}','10'),
                    herd_size=coalesce((value#>>'{limits,activeCattle}')::int,t.herd_size)
                FROM parsed WHERE t.owner_user_id=? AND t.price_vnd=0 AND t.converted_at IS NULL
                """, policy, owner);
        if (updated != 0) return;
        jdbc.update("""
                WITH parsed AS (SELECT ?::jsonb AS value)
                INSERT INTO owner_plan_terms(id,owner_user_id,service_plan_id,herd_size,price_vnd,
                    effective_at,policy_snapshot,policy_revision)
                SELECT gen_random_uuid(),?,p.id,coalesce((value#>>'{limits,activeCattle}')::int,50),
                    0,TIMESTAMPTZ '2000-01-01 00:00:00Z',
                    jsonb_set(jsonb_set(value,'{schemaVersion}','3'),'{limits,farms}','10'),1
                FROM service_plans p CROSS JOIN parsed WHERE p.is_default
                  AND NOT EXISTS (SELECT 1 FROM owner_plan_terms t WHERE t.owner_user_id=?)
                """, policy, owner, owner);
    }

    public static void configureDefaultFormula(JdbcTemplate jdbc, long cattle, int seats, long agent, long vision, boolean enabled) {
        jdbc.update("""
                UPDATE service_plans SET formula=formula || jsonb_build_object(
                    'freeCows',?::bigint,'staffBase',?::int,'staffPerStep',0,
                    'scanOn',?::boolean,'scanBase',?::bigint,'scanPerCow',0,
                    'botOn',?::boolean,'botBase',?::bigint,'botPerCow',0),
                    formula_revision=formula_revision+1 WHERE is_default
                """, cattle, seats, enabled, vision, enabled, agent);
    }
}
