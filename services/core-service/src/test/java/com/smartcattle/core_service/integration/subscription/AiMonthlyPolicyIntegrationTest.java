package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.database.DedicatedTestDatabase;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionOrderRepository;
import com.smartcattle.core_service.domain.subscription.repository.ServicePlanCatalogRepository;
import jakarta.validation.Validation;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Uses only owned schemas in the existing dedicated test database, never dev storage. */
class AiMonthlyPolicyIntegrationTest {
    private static final String V1 = """
            {"schemaVersion":1,"capabilities":["AI_AGENT"],"limits":{"activeCattle":100,"workerSeats":null}}
            """;
    private static final String V2 = """
            {"schemaVersion":2,"capabilities":["AI_AGENT"],
             "limits":{"activeCattle":100,"workerSeats":null,"aiAgentMonthly":31,"aiVisionMonthly":0}}
            """;
    private final String schema = "ai_monthly_policy_" + UUID.randomUUID().toString().replace("-", "");
    private final EntitlementPolicyCodec codec = new EntitlementPolicyCodec();
    private DriverManagerDataSource root;
    private JdbcTemplate jdbc;
    private UUID plan;
    private UUID farm;
    private UUID actor;

    @BeforeEach void prepareOwnedV75Schema() {
        String url = System.getenv("SPRING_DATASOURCE_URL");
        DedicatedTestDatabase.requireTarget(url);
        root = new DriverManagerDataSource(url, System.getenv("SPRING_DATASOURCE_USERNAME"),
                System.getenv("SPRING_DATASOURCE_PASSWORD"));
        flyway("75").migrate();
        jdbc = new JdbcTemplate(new DriverManagerDataSource(url + "?currentSchema=" + schema,
                System.getenv("SPRING_DATASOURCE_USERNAME"), System.getenv("SPRING_DATASOURCE_PASSWORD")));
        plan = UUID.randomUUID(); farm = UUID.randomUUID(); actor = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Monthly quota test')", farm);
        jdbc.update("INSERT INTO users(id,username,email,password) VALUES (?,?,?,'unused')",
                actor, "monthly_" + actor, actor + "@example.test");
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,is_default,billing_period_months,features,limits,
                    entitlement_policy,entitlement_policy_revision)
                VALUES (?,?,'Monthly policy fixture',120000,'VND',false,1,'[]','{}',?::jsonb,1)
                """, plan, "MONTHLY_" + plan, V1);
    }

    @AfterEach void removeOnlyOwnedSchema() {
        if (root != null) {
            assertThat(schema).matches("ai_monthly_policy_[0-9a-f]{32}");
            new JdbcTemplate(root).execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    @Test void v75UpgradePreservesSnapshotsAndChecksums() {
        UUID order = createOrder(V1);
        jdbc.update("""
                INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,source_order_id,
                    effective_at,expires_at,policy_snapshot,policy_revision,policy_origin)
                VALUES (?,?,?,?,'2026-10-01Z','2026-11-01Z',?::jsonb,1,'EXPLICIT')
                """, UUID.randomUUID(), farm, plan, order, V1);
        var ordersBefore = jdbc.queryForList("SELECT * FROM subscription_orders");
        for (var row : ordersBefore) {
            // V256 leaves account purchase metadata unset on existing orders.
            row.put("owner_user_id", null);
            row.put("herd_size", null);
        }
        var termsBefore = jdbc.queryForList("SELECT * FROM farm_entitlement_terms");
        var plansBefore = jdbc.queryForList("SELECT * FROM service_plans ORDER BY id");
        for (var row : plansBefore) {
            // V260 adds the approved formula to the untouched built-in default only.
            boolean builtInDefault = "DEFAULT".equals(row.get("code")) && Boolean.TRUE.equals(row.get("is_default"));
            row.put("formula", builtInDefault ? jdbc.queryForObject("SELECT ?::jsonb", Object.class, """
                    {"baseFeeVnd":0,"perCowVnd":10000,"freeCows":50,"staffBase":2,"staffPerStep":1,"farms":1,
                     "scanOn":true,"scanBase":0,"scanPerCow":1,"botOn":true,"botBase":0,"botPerCow":0.4,
                     "fcrReport":false,"lotProfit":false,"stepCows":50}
                    """) : null);
            row.put("formula_revision", builtInDefault ? 1L : 0L);
        }
        var checksums = jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank");
        flyway("261").migrate();
        var ordersAfter = jdbc.queryForList("SELECT * FROM subscription_orders");
        for (var row : ordersAfter) {
            // Additive payment-resolution columns are not mutations of purchased snapshots.
            assertThat(row).containsEntry("settlement_applied_at", null).containsEntry("checkout_resolved_at", null);
            assertThat(row).containsEntry("payable_vnd", null).containsEntry("upgrade_quote_id", null);
            row.remove("settlement_applied_at");
            row.remove("checkout_resolved_at");
            row.remove("payable_vnd");
            row.remove("upgrade_quote_id");
        }
        assertThat(ordersAfter).isEqualTo(ordersBefore);
        var termsAfter = jdbc.queryForList("SELECT * FROM farm_entitlement_terms");
        for (var row : termsAfter) {
            assertThat(row).containsEntry("converted_at", null).containsEntry("converted_by_quote_id", null);
            row.remove("converted_at");
            row.remove("converted_by_quote_id");
        }
        assertThat(termsAfter).isEqualTo(termsBefore);
        var plansAfter = jdbc.queryForList("SELECT * FROM service_plans ORDER BY id");
        for (var row : plansAfter) {
            // A later migration only renames the seeded default plan's display name; every other column is untouched.
            if ("DEFAULT".equals(row.get("code")) && "Thường".equals(row.get("name"))) row.put("name", "Default plan");
        }
        assertThat(plansAfter).isEqualTo(plansBefore);
        assertThat(jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history WHERE version::int<=75 ORDER BY installed_rank"))
                .isEqualTo(checksums);
        assertThat(jdbc.queryForObject("SELECT subscription_entitlement_policy_valid(?::jsonb)", Boolean.class, V2)).isTrue();
        jdbc.update("UPDATE service_plans SET entitlement_policy=?::jsonb WHERE id=?", V2, plan);
        assertThat(jdbc.queryForObject("SELECT entitlement_policy->>'schemaVersion' FROM service_plans WHERE id=?", String.class, plan))
                .isEqualTo("2");
    }

    @Test void invalidExistingPolicyAbortsUpgradeWithoutRewrite() {
        // Simulate preexisting corruption only in this owned test schema.
        jdbc.execute("ALTER TABLE service_plans DROP CONSTRAINT ck_service_plan_entitlement_policy");
        String invalid = V1.replace("\"workerSeats\":null", "\"workerSeats\":-1");
        jdbc.update("UPDATE service_plans SET entitlement_policy=?::jsonb WHERE id=?", invalid, plan);
        var before = jdbc.queryForList("SELECT * FROM service_plans ORDER BY id");
        assertThatThrownBy(() -> flyway("261").migrate()).hasStackTraceContaining("Existing entitlement policy requires review");
        assertThat(jdbc.queryForList("SELECT * FROM service_plans ORDER BY id")).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT max(version::int) FROM flyway_schema_history WHERE success", Integer.class))
                .isEqualTo(75);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ORDER", "TERM"})
    void corruptExistingPurchasedSnapshotAbortsUpgrade(String source) {
        UUID order = createOrder(V1);
        String invalid = V1.replace("\"workerSeats\":null", "\"workerSeats\":-1");
        if (source.equals("ORDER")) {
            jdbc.execute("ALTER TABLE subscription_orders DROP CONSTRAINT ck_order_entitlement_policy");
            jdbc.update("UPDATE subscription_orders SET entitlement_policy_snapshot=?::jsonb WHERE id=?", invalid, order);
        } else {
            jdbc.execute("ALTER TABLE farm_entitlement_terms DROP CONSTRAINT ck_entitlement_term_policy");
            jdbc.update("""
                    INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,source_order_id,
                        effective_at,expires_at,policy_snapshot,policy_revision,policy_origin)
                    VALUES (?,?,?,?,'2026-10-01Z','2026-11-01Z',?::jsonb,1,'EXPLICIT')
                    """, UUID.randomUUID(), farm, plan, order, invalid);
        }
        var ordersBefore = jdbc.queryForList("SELECT * FROM subscription_orders");
        var termsBefore = jdbc.queryForList("SELECT * FROM farm_entitlement_terms");
        assertThatThrownBy(() -> flyway("261").migrate()).hasStackTraceContaining("Existing entitlement policy requires review");
        assertThat(jdbc.queryForList("SELECT * FROM subscription_orders")).isEqualTo(ordersBefore);
        assertThat(jdbc.queryForList("SELECT * FROM farm_entitlement_terms")).isEqualTo(termsBefore);
        assertThat(jdbc.queryForObject("SELECT max(version::int) FROM flyway_schema_history WHERE success", Integer.class)).isEqualTo(75);
        assertThat(jdbc.queryForObject("SELECT subscription_entitlement_policy_valid(?::jsonb)", Boolean.class, V2)).isFalse();
    }

    @Test void databaseMatchesStrictMonthlyBoundary() {
        flyway("261").migrate();
        assertThat(jdbc.queryForObject("SELECT subscription_entitlement_policy_valid(?::jsonb)", Boolean.class, V2)).isTrue();
        for (String invalid : List.of(V2.replace("\"aiAgentMonthly\":31,", ""),
                V2.replace("\"aiAgentMonthly\":31", "\"aiAgentMonthly\":null"),
                V2.replace("\"aiAgentMonthly\":31", "\"aiAgentMonthly\":-1"),
                V2.replace("\"aiAgentMonthly\":31", "\"aiAgentMonthly\":1.0"),
                V2.replace("\"aiAgentMonthly\":31", "\"aiAgentMonthly\":9223372036854775808"),
                V2.replace("\"aiVisionMonthly\":0", "\"aiVisionMonthly\":1"))) {
            assertThat(jdbc.queryForObject("SELECT subscription_entitlement_policy_valid(?::jsonb)", Boolean.class, invalid)).isFalse();
            assertThatThrownBy(() -> jdbc.update("UPDATE service_plans SET entitlement_policy=?::jsonb WHERE id=?", invalid, plan))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        assertThat(jdbc.queryForObject("SELECT subscription_entitlement_policy_valid(?::jsonb)", Boolean.class, V1)).isTrue();
        for (String valid : List.of(V2.replace("\"aiAgentMonthly\":31", "\"aiAgentMonthly\":0"),
                V2.replace("\"aiAgentMonthly\":31", "\"aiAgentMonthly\":9223372036854775807"),
                V2.replace("[\"AI_AGENT\"]", "[]").replace("\"aiAgentMonthly\":31", "\"aiAgentMonthly\":0"))) {
            assertThat(jdbc.queryForObject("SELECT subscription_entitlement_policy_valid(?::jsonb)", Boolean.class, valid)).isTrue();
            assertThat(codec.decode(valid).schemaVersion()).isEqualTo(2);
        }
    }

    private UUID createOrder(String policy) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO subscription_orders(id,farm_id,actor_id,idempotency_key,plan_id,plan_version,
                    operation,offer,status,created_at,expires_at,entitlement_policy_snapshot,
                    entitlement_policy_revision,entitlement_policy_origin)
                VALUES (?,?,?,?,?,0,'PURCHASE','{}','PREPARED','2026-10-01Z','2090-11-01Z',?::jsonb,1,'EXPLICIT')
                """, id, farm, actor, id.toString(), plan, policy);
        return id;
    }

    private Flyway flyway(String target) {
        var config = Flyway.configure().dataSource(root).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration");
        if (target != null) config.target(target);
        return config.load();
    }
}
