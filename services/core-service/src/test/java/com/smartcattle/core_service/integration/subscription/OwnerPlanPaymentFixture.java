package com.smartcattle.core_service.integration.subscription;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** A published annual flat-price formula isolates payment tests from price changes. */
final class OwnerPlanPaymentFixture {
    private OwnerPlanPaymentFixture() {}

    static final String POLICY = """
            {"schemaVersion":3,"capabilities":["AI_AGENT","AI_VISION","FCR_REPORT","LOT_PROFIT"],
             "limits":{"activeCattle":50,"workerSeats":4,"aiAgentMonthly":50,"aiVisionMonthly":75,"farms":3}}
            """;

    static void plan(JdbcTemplate jdbc, UUID plan, String code, String name, long price) {
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status,formula,formula_revision)
                VALUES (?,?,?,?,'VND',12,'ACTIVE',jsonb_build_object(
                    'baseFeeVnd',?::bigint,'perCowVnd',0,'freeCows',0,'staffBase',3,'staffPerStep',1,'farms',3,
                    'scanOn',true,'scanBase',0,'scanPerCow',1.5,'botOn',true,'botBase',0,'botPerCow',1,
                    'fcrReport',true,'lotProfit',true,'stepCows',50),1)
                """, plan, code, name, price, price);
    }

    static void cleanTerms(JdbcTemplate jdbc, UUID farm) {
        jdbc.update("""
                DELETE FROM owner_plan_terms WHERE source_order_id IN (SELECT id FROM subscription_orders WHERE farm_id=?)
                """, farm);
    }
}
