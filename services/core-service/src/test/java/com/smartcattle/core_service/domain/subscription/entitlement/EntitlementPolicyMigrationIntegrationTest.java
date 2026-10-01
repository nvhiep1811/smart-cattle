package com.smartcattle.core_service.domain.subscription.entitlement;

import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EntitlementPolicyMigrationIntegrationTest {
    private final String schema = "entitlement_policy_" + UUID.randomUUID().toString().replace("-", "");
    private DriverManagerDataSource root;
    private JdbcTemplate jdbc;
    private static final String POLICY = """
            {"schemaVersion":1,"capabilities":["AI_AGENT"],"limits":{"activeCattle":0,"workerSeats":null}}
            """;

    @BeforeEach
    void schemaAtV71() {
        String url = System.getenv("SPRING_DATASOURCE_URL");
        assertThat(url).as("Only the dedicated PostgreSQL test DB is authorized")
                .isEqualTo("jdbc:postgresql://localhost:55432/smartcattle_test");
        root = new DriverManagerDataSource(url, System.getenv("SPRING_DATASOURCE_USERNAME"),
                System.getenv("SPRING_DATASOURCE_PASSWORD"));
        flyway("71").migrate();
        jdbc = new JdbcTemplate(new DriverManagerDataSource(url + "?currentSchema=" + schema,
                System.getenv("SPRING_DATASOURCE_USERNAME"), System.getenv("SPRING_DATASOURCE_PASSWORD")));
    }

    @AfterEach
    void removeOnlyOwnedSchema() {
        if (root != null) {
            assertThat(schema).matches("entitlement_policy_[0-9a-f]{32}");
            new JdbcTemplate(root).execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    @Test
    void upgradingPreservesHistoricalOfferDataAndChecksumsWithoutGuessingPolicies() {
        UUID farm = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        UUID plan = createPlan();
        UUID subscription = UUID.randomUUID();
        UUID order = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Preserved farm')", farm);
        jdbc.update("INSERT INTO users(id,username,email,password) VALUES (?,'policy_owner','policy_owner@example.test','hash')", user);
        jdbc.update("""
                INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at,expires_at)
                VALUES (?,?,?,'ACTIVE','2026-10-01Z','2026-11-01Z')
                """, subscription, farm, plan);
        jdbc.update("""
                INSERT INTO subscription_orders(id,farm_id,actor_id,idempotency_key,plan_id,plan_version,
                    operation,offer,status,created_at,expires_at)
                VALUES (?,?,?,'preserved',?,0,'RENEW','{"limits":{"anything":"old metadata"}}',
                    'PREPARED','2026-10-01Z','2026-10-02Z')
                """, order, farm, user, plan);
        var beforePlan = jdbc.queryForMap("SELECT id,code,name,price,features,limits FROM service_plans WHERE id=?", plan);
        var beforeSubscription = jdbc.queryForMap("SELECT * FROM farm_subscriptions WHERE id=?", subscription);
        var beforeOrder = jdbc.queryForMap("SELECT * FROM subscription_orders WHERE id=?", order);
        var checksums = jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history WHERE success AND version IS NOT NULL ORDER BY installed_rank");

        flyway(null).migrate();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_entitlement_rollout", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForMap("SELECT id,code,name,price,features,limits FROM service_plans WHERE id=?", plan)).isEqualTo(beforePlan);
        assertThat(jdbc.queryForMap("SELECT * FROM farm_subscriptions WHERE id=?", subscription)).isEqualTo(beforeSubscription);
        var afterOrder = jdbc.queryForMap("SELECT * FROM subscription_orders WHERE id=?", order);
        beforeOrder.forEach((key, value) -> assertThat(afterOrder.get(key)).isEqualTo(value));
        assertThat(afterOrder.get("entitlement_policy_snapshot")).isNull();
        assertThat(afterOrder.get("entitlement_policy_origin")).isEqualTo("UNCONFIGURED");
        assertThat(jdbc.queryForMap("SELECT entitlement_policy,entitlement_policy_revision FROM service_plans WHERE id=?", plan))
                .containsEntry("entitlement_policy", null).containsEntry("entitlement_policy_revision", 0L);
        assertThat(jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history WHERE success AND version::int <= 71 ORDER BY installed_rank"))
                .isEqualTo(checksums);
        var cutoff = jdbc.queryForMap("SELECT * FROM subscription_entitlement_rollout");
        flyway(null).migrate();
        assertThat(jdbc.queryForMap("SELECT * FROM subscription_entitlement_rollout")).isEqualTo(cutoff);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_entitlement_terms", Integer.class)).isZero();

        // Existing local offers keep their data; explicit policy snapshots require a revision.
        assertThatThrownBy(() -> jdbc.update("UPDATE subscription_orders SET entitlement_policy_origin='EXPLICIT' WHERE id=?", order))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE subscription_orders SET entitlement_policy_origin='LEGACY_COMPAT',entitlement_policy_snapshot=?::jsonb WHERE id=?", POLICY, order))
                .isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update("UPDATE subscription_orders SET entitlement_policy_origin='EXPLICIT',entitlement_policy_snapshot=?::jsonb,entitlement_policy_revision=1 WHERE id=?", POLICY, order);
        String term = """
                INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,subscription_id,source_order_id,
                    effective_at,expires_at,policy_snapshot,policy_revision,policy_origin)
                VALUES (?,?,?,?,?,'2026-10-01Z','2026-11-01Z',?::jsonb,1,'EXPLICIT')
                """;
        jdbc.update(term, UUID.randomUUID(), farm, plan, subscription, order, POLICY);
        assertThatThrownBy(() -> jdbc.update(term, UUID.randomUUID(), farm, plan, subscription, order, POLICY))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void freshSchemaStartsUnconfiguredWithOnePersistentRolloutCutoff() {
        String freshSchema = schema + "_fresh";
        assertThat(freshSchema).matches("entitlement_policy_[0-9a-f]{32}_fresh");
        try {
            Flyway.configure().dataSource(root).schemas(freshSchema).defaultSchema(freshSchema)
                    .locations("classpath:db/migration").target("72").load().migrate();
            String url = System.getenv("SPRING_DATASOURCE_URL");
            var fresh = new JdbcTemplate(new DriverManagerDataSource(url + "?currentSchema=" + freshSchema,
                    System.getenv("SPRING_DATASOURCE_USERNAME"), System.getenv("SPRING_DATASOURCE_PASSWORD")));
            assertThat(fresh.queryForObject("SELECT max(version::int) FROM flyway_schema_history", Integer.class)).isEqualTo(72);
            assertThat(fresh.queryForObject("SELECT count(*) FROM farm_entitlement_terms", Integer.class)).isZero();
            assertThat(fresh.queryForMap("SELECT entitlement_policy,entitlement_policy_revision FROM service_plans WHERE is_default"))
                    .containsEntry("entitlement_policy", null).containsEntry("entitlement_policy_revision", 0L);
            assertThat(fresh.queryForMap("SELECT id,legacy_reviewed FROM subscription_entitlement_rollout"))
                    .containsEntry("id", 1).containsEntry("legacy_reviewed", false);
        } finally {
            new JdbcTemplate(root).execute("DROP SCHEMA IF EXISTS " + freshSchema + " CASCADE");
        }
    }

    @Test
    void databaseRejectsAmbiguousPoliciesAndInvalidStateBindings() {
        flyway(null).migrate();
        UUID plan = createPlan();
        for (String invalid : List.of("null", "[]", "{}", POLICY.replace("\"activeCattle\":0,", ""),
                POLICY.replace("\"activeCattle\":0", "\"activeCattle\":-1"),
                POLICY.replace("\"activeCattle\":0", "\"activeCattle\":1.0"),
                POLICY.replace("\"activeCattle\":0", "\"activeCattle\":9223372036854775808"),
                POLICY.replace("\"workerSeats\":null", "\"workerSeats\":true"),
                POLICY.replace("\"schemaVersion\":1", "\"schemaVersion\":2"),
                POLICY.replace("\"AI_AGENT\"", "\"UNKNOWN\""),
                POLICY.replace("[\"AI_AGENT\"]", "[\"AI_AGENT\",\"AI_AGENT\"]"),
                POLICY.replace("\"workerSeats\":null", "\"workerSeats\":null,\"unknown\":5"))) {
            assertThatThrownBy(() -> jdbc.update("UPDATE service_plans SET entitlement_policy=?::jsonb,entitlement_policy_revision=1 WHERE id=?", invalid, plan))
                    .as("Reject policy: %s", invalid).isInstanceOf(DataIntegrityViolationException.class);
        }
        assertThatThrownBy(() -> jdbc.update("UPDATE service_plans SET entitlement_policy=?::jsonb WHERE id=?", POLICY, plan))
                .isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update("UPDATE service_plans SET entitlement_policy=?::jsonb,entitlement_policy_revision=1 WHERE id=?", POLICY, plan);
        assertThat(jdbc.queryForObject("SELECT entitlement_policy_revision FROM service_plans WHERE id=?", Long.class, plan)).isEqualTo(1L);
    }

    @Test
    void timelineRejectsCrossTenantReferencesAndNonPositiveIntervals() {
        flyway(null).migrate();
        UUID firstFarm = UUID.randomUUID();
        UUID secondFarm = UUID.randomUUID();
        UUID plan = createPlan();
        UUID subscription = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'First farm'),(?,'Second farm')", firstFarm, secondFarm);
        jdbc.update("""
                INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at,expires_at)
                VALUES (?,?,?,'ACTIVE','2026-10-01Z','2026-11-01Z')
                """, subscription, firstFarm, plan);
        String insert = """
                INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,subscription_id,
                    effective_at,expires_at,policy_snapshot,policy_revision,policy_origin)
                VALUES (?,?,?,?,'2026-10-01Z',?::timestamptz,?::jsonb,?,'EXPLICIT')
                """;
        assertThatThrownBy(() -> jdbc.update(insert, UUID.randomUUID(), secondFarm, plan, subscription, "2026-11-01Z", POLICY, 1L))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(insert, UUID.randomUUID(), firstFarm, plan, subscription, "2026-10-01Z", POLICY, 1L))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(insert, UUID.randomUUID(), firstFarm, plan, subscription, "2026-11-01Z", null, null))
                .isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update(insert, UUID.randomUUID(), firstFarm, plan, subscription, "2026-11-01Z", POLICY, 1L);
        jdbc.update("""
                INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,effective_at,expires_at,policy_origin)
                VALUES (?,?,?,'2026-11-01Z','2026-12-01Z','LEGACY_COMPAT')
                """, UUID.randomUUID(), firstFarm, plan);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_entitlement_terms", Integer.class)).isEqualTo(2);
    }

    private UUID createPlan() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,is_default,features,limits)
                VALUES (?,?,'Policy fixture',120000,false,'["display only"]','{"arbitrary":"legacy"}')
                """, id, "POLICY_" + id);
        return id;
    }

    private Flyway flyway(String target) {
        var configuration = Flyway.configure().dataSource(root).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration");
        configuration.target(target != null ? target : "72");
        return configuration.load();
    }
}
