package com.smartcattle.core_service.integration.support;

import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class SupportTicketMigrationIntegrationTest {
    @Autowired DataSource dataSource;

    @Test void emptySchemaMigratesThroughSupportTablesAndCleansUpItsOwnSchema() throws Exception {
        try (var connection = dataSource.getConnection()) {
            assertThat(connection.getMetaData().getURL())
                    .matches("jdbc:postgresql://(?:localhost|127\\.0\\.0\\.1)(?::\\d+)?/[^?]+(?:\\?.*)?");
        }
        String schema = "phase2c_support_migration_" + UUID.randomUUID().toString().replace("-", "");
        assertThat(schema).matches("phase2c_support_migration_[0-9a-f]{32}");
        try {
            Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration").target("30").load().migrate();
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                String previousSchema = connection.getSchema();
                try {
                    connection.setSchema(schema);
                    try (var result = statement.executeQuery("SELECT count(*) FROM support_tickets")) {
                        assertThat(result.next()).isTrue();
                        assertThat(result.getInt(1)).isZero();
                    }
                    try (var result = statement.executeQuery("SELECT count(*) FROM support_ticket_audit_logs")) {
                        assertThat(result.next()).isTrue();
                        assertThat(result.getInt(1)).isZero();
                    }
                    try (var result = statement.executeQuery("SELECT success FROM flyway_schema_history WHERE version='30'")) {
                        assertThat(result.next()).isTrue();
                        assertThat(result.getBoolean(1)).isTrue();
                    }
                } finally { connection.setSchema(previousSchema); }
            }
        } finally {
            // Exact generated schema only, on the disposable target asserted above; never the shared test/app schema.
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                statement.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
            }
        }
    }
}
