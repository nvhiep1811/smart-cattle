package com.smartcattle.core_service.integration.subscription;

import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class ServicePlanMigrationIntegrationTest {
    @Autowired DataSource dataSource;

    @Test void upgradePreservesLegacyOfferWithoutInventingItsBillingPeriod() throws Exception {
        try (var connection = dataSource.getConnection()) {
            // Keep the migration test bounded to a local PostgreSQL instance while
            // allowing the developer/test container to choose its mapped port and DB name.
            assertThat(connection.getMetaData().getURL())
                    .matches("jdbc:postgresql://(?:localhost|127\\.0\\.0\\.1)(?::\\d+)?/[^?]+(?:\\?.*)?");
        }
        String schema = "phase2c_catalog_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        assertThat(schema).matches("phase2c_catalog_upgrade_[0-9a-f]{32}");
        try {
            Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration").target("18").load().migrate();
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                String original = connection.getSchema();
                try {
                    connection.setSchema(schema);
                    statement.execute("""
                            INSERT INTO service_plans(id,code,name,price,status)
                            VALUES ('00000000-0000-0000-0000-000000000099','LEGACY_PAID','Preserved',1234.50,'ACTIVE')
                            """);
                } finally { connection.setSchema(original); }
            }
            Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration").target("19").load().migrate();
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                String original = connection.getSchema();
                try {
                    connection.setSchema(schema);
                    try (var result = statement.executeQuery("SELECT * FROM service_plans ORDER BY code")) {
                        assertThat(result.next()).isTrue();
                        assertThat(result.getString("code")).isEqualTo("DEFAULT");
                        assertThat(result.getString("currency")).isEqualTo("VND");
                        assertThat(result.getObject("billing_period_months")).isNull();
                        assertThat(result.next()).isTrue();
                        assertThat(result.getString("name")).isEqualTo("Preserved");
                        assertThat(result.getBigDecimal("price")).isEqualByComparingTo("1234.50");
                        assertThat(result.getString("status")).isEqualTo("ACTIVE");
                        assertThat(result.getString("currency")).isNull();
                        assertThat(result.getObject("billing_period_months")).isNull();
                        assertThat(result.getString("features")).isEqualTo("[]");
                        assertThat(result.getString("limits")).isEqualTo("{}");
                        assertThat(result.next()).isFalse();
                    }
                } finally { connection.setSchema(original); }
            }
        } finally {
            // Drop only this generated test schema on the verified disposable database.
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                statement.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
            }
        }
    }
}
