package com.smartcattle.core_service.integration.support;

import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class SupportTicketWorkflowMigrationIntegrationTest {
    @Autowired DataSource dataSource;

    @Test void migrationsThroughWorkflowPreserveTheCreateAuditInvariant() throws Exception {
        try (var connection = dataSource.getConnection()) {
            assertThat(connection.getMetaData().getURL())
                    .matches("jdbc:postgresql://(?:localhost|127\\.0\\.0\\.1)(?::\\d+)?/[^?]+(?:\\?.*)?");
        }
        String schema = "support_workflow_migration_" + UUID.randomUUID().toString().replace("-", "");
        assertThat(schema).matches("support_workflow_migration_[0-9a-f]{32}");
        try {
            Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration").target("31").load().migrate();
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                String original = connection.getSchema();
                try {
                    connection.setSchema(schema);
                    try (var result = statement.executeQuery("SELECT count(*) FROM support_ticket_messages")) {
                        assertThat(result.next()).isTrue();
                        assertThat(result.getLong(1)).isZero();
                    }
                    try (var result = statement.executeQuery("SELECT success FROM flyway_schema_history WHERE version='31'")) {
                        assertThat(result.next()).isTrue();
                        assertThat(result.getBoolean(1)).isTrue();
                    }
                    try (var result = statement.executeQuery("SELECT indexdef FROM pg_indexes WHERE schemaname=current_schema() AND indexname='idx_support_ticket_audit_create'")) {
                        assertThat(result.next()).isTrue();
                        assertThat(result.getString(1)).contains("UNIQUE", "CREATE");
                    }
                } finally { connection.setSchema(original); }
            }
        } finally {
            // Only this validated UUID test schema on the exact disposable target above.
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                statement.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
            }
        }
    }
}
