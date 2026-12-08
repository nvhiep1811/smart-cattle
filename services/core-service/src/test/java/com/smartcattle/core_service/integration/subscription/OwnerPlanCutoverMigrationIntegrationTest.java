package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.database.DedicatedTestDatabase;
import java.math.BigDecimal;
import java.sql.DriverManager;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OwnerPlanCutoverMigrationIntegrationTest {
    @Test
    void liveLegacyPaidTermPreventsRetirement() throws Exception {
        withLegacySchema((schema, jdbc) -> {
            var member = owner(jdbc);
            UUID plan = paidPlan(jdbc);
            UUID subscription = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at,expires_at,contracted_price_vnd)
                    VALUES (?,?,?,'ACTIVE',now()-interval '1 day',now()+interval '60 days',1200000)
                    """, subscription, member.farm(), plan);

            assertThatThrownBy(() -> migrate(schema, "263")).isInstanceOf(FlywayException.class)
                    .hasMessageContaining("LEGACY_PAID_COVERAGE_REQUIRES_REVIEW");
            assertThat(jdbc.queryForObject("SELECT contracted_price_vnd FROM farm_subscriptions WHERE id=?",
                    BigDecimal.class, subscription)).isEqualByComparingTo("1200000");
            assertThat(jdbc.queryForObject("SELECT to_regclass('owner_current_plan') IS NULL", Boolean.class)).isTrue();
        });
    }

    @Test
    void unresolvedLegacyCheckoutPreventsRetirement() throws Exception {
        withLegacySchema((schema, jdbc) -> {
            var member = owner(jdbc);
            UUID order = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO subscription_orders(id,farm_id,actor_id,idempotency_key,plan_id,plan_version,
                                                    operation,offer,status,created_at,expires_at)
                    VALUES (?,?,?,'test-cutover',?,0,'PURCHASE','{}','PREPARED',now(),now()+interval '1 hour')
                    """, order, member.farm(), member.user(), paidPlan(jdbc));

            assertThatThrownBy(() -> migrate(schema, "263")).isInstanceOf(FlywayException.class)
                    .hasMessageContaining("LEGACY_CHECKOUT_REQUIRES_REVIEW");
            assertThat(jdbc.queryForObject("SELECT status FROM subscription_orders WHERE id=?", String.class, order))
                    .isEqualTo("PREPARED");
        });
    }

    @Test
    void legacyFreeOnlySchemaStillUpgrades() throws Exception {
        withLegacySchema((schema, jdbc) -> {
            var member = owner(jdbc);
            jdbc.update("""
                    INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at)
                    SELECT ?,?,id,'ACTIVE',now() FROM service_plans WHERE is_default
                    """, UUID.randomUUID(), member.farm());

            migrate(schema, "263");
            assertThat(jdbc.queryForObject("SELECT to_regclass('farm_subscriptions') IS NULL", Boolean.class)).isTrue();
            assertThat(jdbc.queryForObject("SELECT price_vnd=0 FROM owner_current_plan WHERE owner_user_id=?",
                    Boolean.class, member.user())).isTrue();
        });
    }

    private static Member owner(JdbcTemplate jdbc) {
        UUID user = UUID.randomUUID();
        UUID farm = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,username,email,password) VALUES (?,?,?,'fixture')",
                user, "qa_" + user, user + "@example.test");
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Cutover QA')", farm);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",
                UUID.randomUUID(), farm, user);
        return new Member(user, farm);
    }

    private static UUID paidPlan(JdbcTemplate jdbc) {
        UUID plan = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status)
                VALUES (?,'QA_LEGACY_PAID','Legacy paid fixture',1200000,'VND',12,'ACTIVE')
                """, plan);
        return plan;
    }

    private static void withLegacySchema(Scenario scenario) throws Exception {
        String url = DedicatedTestDatabase.requireConfiguredTarget();
        String schema = "owner_cutover_qa_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = DriverManager.getConnection(url, user(), password())) {
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isEqualTo("smartcattle_test");
            try {
                migrate(schema, "261");
                connection.setSchema(schema);
                scenario.run(schema, jdbc);
            } finally {
                assertThat(schema).matches("owner_cutover_qa_[a-f0-9]{32}");
                jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
            }
        }
    }

    private static void migrate(String schema, String version) {
        Flyway.configure().dataSource(DedicatedTestDatabase.requireConfiguredTarget(), user(), password())
                .defaultSchema(schema).schemas(schema).locations("classpath:db/migration").target(version).load().migrate();
    }

    private static String user() { return System.getenv("SPRING_DATASOURCE_USERNAME"); }
    private static String password() { return System.getenv("SPRING_DATASOURCE_PASSWORD"); }
    private record Member(UUID user, UUID farm) { }
    @FunctionalInterface private interface Scenario { void run(String schema, JdbcTemplate jdbc) throws Exception; }
}
