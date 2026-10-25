package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;

import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.entitlement.LegacyEntitlementReviewService;
import com.smartcattle.core_service.domain.subscription.entitlement.LegacyEntitlementReviewRepository;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Test-only readiness setup before startup validation; never a production bypass or quota seed. */
@TestConfiguration(proxyBeanMethods = false)
public class EntitlementEnforceTestConfiguration {
    @Bean
    FlywayMigrationStrategy prepareOwnedEnforceSchema() {
        return flyway -> {
            String schema = flyway.getConfiguration().getDefaultSchema();
            if (!Set.of("entitlement_cattle_verify", "entitlement_worker_verify", "entitlement_ai_verify").contains(schema)) {
                throw new IllegalStateException("Synthetic readiness setup is restricted to the three owned ENFORCE test schemas");
            }
            JdbcTemplate jdbc = new JdbcTemplate(flyway.getConfiguration().getDataSource());
            if (!"smartcattle_test".equals(jdbc.queryForObject("SELECT current_database()", String.class))) {
                throw new IllegalStateException("Synthetic readiness setup requires the dedicated test database");
            }
            flyway.migrate();
            if (!schema.equals(jdbc.queryForObject("SELECT current_schema()", String.class))) {
                throw new IllegalStateException("Unexpected schema for synthetic readiness setup");
            }
            new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())).executeWithoutResult(tx -> {
                jdbc.queryForList("SELECT id FROM service_plans WHERE is_default OR (status='ACTIVE' AND price>0)", UUID.class)
                        .forEach(plan -> EntitlementTestFixtures.configure(jdbc, plan));
                new LegacyEntitlementReviewService(new LegacyEntitlementReviewRepository(jdbc), new EntitlementPolicyCodec()).review();
            });
        };
    }
}
