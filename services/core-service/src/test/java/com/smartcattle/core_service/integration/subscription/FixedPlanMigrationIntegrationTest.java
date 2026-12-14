package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.database.DedicatedTestDatabase;
import java.math.BigDecimal;
import java.sql.DriverManager;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T26 + High 01 migration verification for V268 (fixed pricing, shared caps, v4 policy constraints):
 * - Empty DB 0 -> 268 seeds shared caps (1000/10/100/5h), Free v4 fixed policy & 0 VND period prices.
 * - Upgrade DB 267 -> 268 preserves existing v3 paid/free terms and custom plan IDs/prices untouched.
 * - Enforces schemaVersion 3 requires herd_size IS NOT NULL AND > 0, while schemaVersion 4 forbids herd_size.
 * - Re-running Flyway migrate is idempotent.
 */
class FixedPlanMigrationIntegrationTest {
    private static final String V3_POLICY = """
            {"schemaVersion":3,"capabilities":["AI_AGENT","AI_VISION","FCR_REPORT"],
             "limits":{"activeCattle":150,"workerSeats":6,"aiAgentMonthly":150,"aiVisionMonthly":225,"farms":3}}
            """;
    private static final String V4_POLICY = """
            {"schemaVersion":4,"capabilities":["AI_AGENT","AI_VISION","FCR_REPORT","LOT_PROFIT","SUPPORT_PRIORITY"],
             "limits":{"aiAgentWindowLimit":200,"aiVisionWindowLimit":1000,"aiWindowHours":5}}
            """;

    @Test
    void upgradesBundledCatalogWithoutRewritingExistingContracts() throws Exception {
        withSchema("272", (schema, jdbc) -> {
            jdbc.update("""
                    INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status)
                    VALUES (gen_random_uuid(),'OWNER_STANDARD','Tiêu chuẩn',1240000,'VND',12,'ACTIVE'),
                           (gen_random_uuid(),'OWNER_PROFESSIONAL','Chuyên nghiệp',2240000,'VND',12,'ACTIVE')
                    """);
            UUID owner = UUID.randomUUID();
            jdbc.update("INSERT INTO users(id,username,email,password) VALUES (?,?,?,'fixture')",
                    owner, "legacy_" + owner, owner + "@example.test");
            jdbc.update("""
                    INSERT INTO owner_plan_terms(id,owner_user_id,service_plan_id,herd_size,price_vnd,
                            effective_at,expires_at,policy_snapshot,policy_revision)
                    SELECT gen_random_uuid(),?,id,200,price,now(),now()+interval '1 year',?::jsonb,1
                    FROM service_plans WHERE code='OWNER_STANDARD'
                    """, owner, V3_POLICY);
            migrate(schema, "273");
            assertThat(jdbc.queryForList("""
                    SELECT pp.price_vnd FROM service_plans p JOIN service_plan_period_prices pp
                    ON p.id=pp.service_plan_id WHERE p.pricing_model='FIXED_PERIOD' AND pp.status='ACTIVE'
                    AND p.fixed_policy->'limits'->>'aiWindowHours'='5'
                    ORDER BY p.tier_rank,pp.billing_period_months
                    """, Long.class)).containsExactly(0L, 0L, 199000L, 1990000L, 399000L, 3990000L);
            assertThat(jdbc.queryForObject("""
                    SELECT herd_size=200 AND price_vnd=1240000 AND policy_snapshot=?::jsonb
                    FROM owner_plan_terms WHERE owner_user_id=?
                    """, Boolean.class, V3_POLICY, owner)).isTrue();
            assertThat(migrate(schema, "273")).isZero();
        });
    }

    @Test
    void emptyDatabaseMigratesCleanlyToV268WithSharedCapsAndFixedFreeOffer() throws Exception {
        withSchema(null, (schema, jdbc) -> {
            migrate(schema, "268");
            // Shared caps singleton seeded at 1000 cattle, 10 farms, 100 workers, 5h window
            var caps = jdbc.queryForMap("SELECT active_cattle_cap, farms_cap, worker_seats_cap, ai_window_hours, revision FROM subscription_shared_caps WHERE singleton = TRUE");
            assertThat(((Number) caps.get("active_cattle_cap")).intValue()).isEqualTo(1000);
            assertThat(((Number) caps.get("farms_cap")).intValue()).isEqualTo(10);
            assertThat(((Number) caps.get("worker_seats_cap")).intValue()).isEqualTo(100);
            assertThat(((Number) caps.get("ai_window_hours")).intValue()).isEqualTo(5);
            assertThat(((Number) caps.get("revision")).longValue()).isEqualTo(1L);

            // Default Free plan retains legacy v3 view AND gains v4 fixed offer (20 vision / 10 agent / 5h)
            assertThat(jdbc.queryForObject("SELECT count(*) FROM owner_free_offer", Integer.class)).isEqualTo(1);
            var fixedFree = jdbc.queryForMap("SELECT plan_id, revision, policy::text AS policy FROM owner_free_fixed_offer");
            assertThat(fixedFree.get("revision")).isEqualTo(1L);
            assertThat((String) fixedFree.get("policy")).contains("\"schemaVersion\": 4", "\"aiVisionWindowLimit\": 20", "\"aiAgentWindowLimit\": 10", "\"aiWindowHours\": 5");

            // Idempotent re-run
            var second = migrate(schema, "268");
            assertThat(second).isZero();
        });
    }

    @Test
    void upgradeFromV267PreservesLegacyV3TermsCustomPlansAndEnforcesVersionBranchedConstraints() throws Exception {
        withSchema("267", (schema, jdbc) -> {
            UUID ownerId = UUID.randomUUID();
            UUID customPlanId = UUID.randomUUID();
            UUID legacyTermId = UUID.randomUUID();
            jdbc.update("INSERT INTO users(id,username,email,password) VALUES (?,?,?,'fixture')",
                    ownerId, "legacy_" + ownerId, ownerId + "@example.test");
            jdbc.update("""
                    INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status,formula,formula_revision)
                    VALUES (?,'CUSTOM_LEGACY_VIP','Gói VIP cũ',2740000,'VND',12,'ACTIVE',
                            '{"baseFeeVnd":490000,"perCowVnd":15000,"freeCows":0,"staffBase":3,"staffPerStep":1,"farms":3,"scanOn":true,"scanBase":0,"scanPerCow":1.5,"botOn":true,"botBase":0,"botPerCow":1,"fcrReport":true,"lotProfit":true,"stepCows":50}'::jsonb, 2)
                    """, customPlanId);
            jdbc.update("""
                    INSERT INTO owner_plan_terms(id,owner_user_id,service_plan_id,herd_size,price_vnd,effective_at,expires_at,policy_snapshot,policy_revision)
                    VALUES (?,?,?,150,2740000,now()-interval '10 days',now()+interval '355 days',?::jsonb,2)
                    """, legacyTermId, ownerId, customPlanId, V3_POLICY);

            migrate(schema, "268");

            // Custom plan ID, name, price, formula_revision preserved untouched
            var custom = jdbc.queryForMap("SELECT id, name, price, pricing_model, formula_revision FROM service_plans WHERE code='CUSTOM_LEGACY_VIP'");
            assertThat(custom.get("id")).isEqualTo(customPlanId);
            assertThat(custom.get("name")).isEqualTo("Gói VIP cũ");
            assertThat((BigDecimal) custom.get("price")).isEqualByComparingTo("2740000");
            assertThat(custom.get("pricing_model")).isEqualTo("LEGACY_FORMULA");
            assertThat(((Number) custom.get("formula_revision")).longValue()).isEqualTo(2L);

            // Existing legacy v3 term preserved
            var preserved = jdbc.queryForMap("SELECT herd_size, price_vnd FROM owner_plan_terms WHERE id=?", legacyTermId);
            assertThat(((Number) preserved.get("herd_size")).intValue()).isEqualTo(150);
            assertThat((BigDecimal) preserved.get("price_vnd")).isEqualByComparingTo("2740000");

            // High 01: v3 term missing herd_size MUST be rejected by PostgreSQL CHECK
            UUID secondOwner = UUID.randomUUID();
            jdbc.update("INSERT INTO users(id,username,email,password) VALUES (?,?,?,'fixture')",
                    secondOwner, "v4_" + secondOwner, secondOwner + "@example.test");
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO owner_plan_terms(id,owner_user_id,service_plan_id,herd_size,price_vnd,effective_at,expires_at,policy_snapshot,policy_revision)
                    VALUES (?,?,?,NULL,199000,now(),now()+interval '30 days',?::jsonb,1)
                    """, UUID.randomUUID(), secondOwner, customPlanId, V3_POLICY))
                    .isInstanceOf(DataIntegrityViolationException.class);

            // High 01: v4 term with herd_size set MUST be rejected
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO owner_plan_terms(id,owner_user_id,service_plan_id,herd_size,price_vnd,effective_at,expires_at,policy_snapshot,policy_revision)
                    VALUES (?,?,?,50,399000,now(),now()+interval '30 days',?::jsonb,1)
                    """, UUID.randomUUID(), secondOwner, customPlanId, V4_POLICY))
                    .isInstanceOf(DataIntegrityViolationException.class);

            // High 01: v4 term with herd_size = NULL and valid v4 snapshot succeeds!
            UUID v4TermId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO owner_plan_terms(id,owner_user_id,service_plan_id,herd_size,price_vnd,effective_at,expires_at,policy_snapshot,policy_revision)
                    VALUES (?,?,?,NULL,399000,now(),now()+interval '30 days',?::jsonb,1)
                    """, v4TermId, secondOwner, customPlanId, V4_POLICY);
            assertThat(jdbc.queryForObject("SELECT herd_size IS NULL FROM owner_plan_terms WHERE id=?", Boolean.class, v4TermId))
                    .isTrue();

            // High 01: invalid v4 policy (aiWindowHours = 0) rejected
            UUID thirdOwner = UUID.randomUUID();
            jdbc.update("INSERT INTO users(id,username,email,password) VALUES (?,?,?,'fixture')",
                    thirdOwner, "badv4_" + thirdOwner, thirdOwner + "@example.test");
            String badV4 = """
                    {"schemaVersion":4,"capabilities":["AI_VISION"],"limits":{"aiAgentWindowLimit":0,"aiVisionWindowLimit":20,"aiWindowHours":0}}
                    """;
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO owner_plan_terms(id,owner_user_id,service_plan_id,herd_size,price_vnd,effective_at,expires_at,policy_snapshot,policy_revision)
                    VALUES (?,?,?,NULL,199000,now(),now()+interval '30 days',?::jsonb,1)
                    """, UUID.randomUUID(), thirdOwner, customPlanId, badV4))
                    .isInstanceOf(DataIntegrityViolationException.class);
        });
    }

    private static void withSchema(String initialTarget, Scenario scenario) throws Exception {
        String url = DedicatedTestDatabase.requireConfiguredTarget();
        String schema = "fixed_plan_v268_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = DriverManager.getConnection(url, user(), password())) {
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isEqualTo("smartcattle_test");
            try {
                if (initialTarget != null) migrate(schema, initialTarget);
                else jdbc.execute("CREATE SCHEMA " + schema);
                connection.setSchema(schema);
                scenario.run(schema, jdbc);
            } finally {
                assertThat(schema).matches("fixed_plan_v268_[a-f0-9]{32}");
                jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
            }
        }
    }

    private static int migrate(String schema, String version) {
        return Flyway.configure().dataSource(DedicatedTestDatabase.requireConfiguredTarget(), user(), password())
                .defaultSchema(schema).schemas(schema).locations("classpath:db/migration").target(version).load()
                .migrate().migrationsExecuted;
    }

    private static String user() { return System.getenv("SPRING_DATASOURCE_USERNAME"); }
    private static String password() { return System.getenv("SPRING_DATASOURCE_PASSWORD"); }
    @FunctionalInterface private interface Scenario { void run(String schema, JdbcTemplate jdbc) throws Exception; }
}
