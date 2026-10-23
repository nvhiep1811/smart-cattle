package com.smartcattle.core_service.integration.support;

import java.sql.SQLException;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
class SupportTicketClassificationMigrationIntegrationTest {
    @Autowired DataSource dataSource;

    @Test void upgradePreservesExistingAuditAndConstraintsWhileAcceptingClassification() throws Exception {
        try (var connection = dataSource.getConnection()) {
            assertThat(connection.getMetaData().getURL())
                    .matches("jdbc:postgresql://(?:localhost|127\\.0\\.0\\.1)(?::\\d+)?/[^?]+(?:\\?.*)?");
        }
        String schema = "classification_migration_" + UUID.randomUUID().toString().replace("-", "");
        assertThat(schema).matches("classification_migration_[0-9a-f]{32}");
        try {
            Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration").target("31").load().migrate();
            try (var connection = dataSource.getConnection(); var sql = connection.createStatement()) {
                String original = connection.getSchema();
                try {
                    connection.setSchema(schema);
                    sql.execute("INSERT INTO users(id,username,email,password) VALUES ('10000000-0000-0000-0000-000000000001','fixture','fixture@example.test','unused')");
                    sql.execute("INSERT INTO farms(id,name) VALUES ('20000000-0000-0000-0000-000000000001','Fixture')");
                    sql.execute("""
                            INSERT INTO support_tickets(id,farm_id,created_by,title,content,category,priority)
                            VALUES ('30000000-0000-0000-0000-000000000001','20000000-0000-0000-0000-000000000001',
                            '10000000-0000-0000-0000-000000000001','Title','Body','OTHER','NORMAL')
                            """);
                    String prefix = """
                            INSERT INTO support_ticket_audit_logs(id,ticket_id,farm_id,actor_id,action,from_version,to_version,detail)
                            VALUES (gen_random_uuid(),'30000000-0000-0000-0000-000000000001',
                            '20000000-0000-0000-0000-000000000001','10000000-0000-0000-0000-000000000001',
                            """;
                    sql.execute(prefix + "'CREATE',NULL,NULL,'{\"legacy\":true}')");
                    sql.execute(prefix + "'REPLY',0,1,'{\"legacy\":true}')");
                    sql.execute(prefix + "'ASSIGN',1,2,'{\"legacy\":true}')");
                    sql.execute(prefix + "'CHANGE_STATUS',2,3,'{\"legacy\":true}')");
                    // V31 must reject the new action before upgrade; this runs in autocommit mode.
                    assertThat(assertThrows(SQLException.class,
                            () -> sql.execute(prefix + "'UPDATE_CLASSIFICATION',3,4,'{}')")).getSQLState()).isEqualTo("22001");
                } finally { connection.setSchema(original); }
            }
            Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration").target("33").load().migrate();
            try (var connection = dataSource.getConnection(); var sql = connection.createStatement()) {
                String original = connection.getSchema();
                try {
                    connection.setSchema(schema);
                    try (var rows = sql.executeQuery("SELECT count(*) FROM support_ticket_audit_logs WHERE detail='{\"legacy\":true}'::jsonb")) {
                        assertThat(rows.next()).isTrue();
                        assertThat(rows.getLong(1)).isEqualTo(4);
                    }
                    String prefix = """
                            INSERT INTO support_ticket_audit_logs(id,ticket_id,farm_id,actor_id,action,from_version,to_version)
                            VALUES (gen_random_uuid(),'30000000-0000-0000-0000-000000000001',
                            '20000000-0000-0000-0000-000000000001','10000000-0000-0000-0000-000000000001',
                            """;
                    assertThat(sql.executeUpdate(prefix + "'UPDATE_CLASSIFICATION',3,4)")).isEqualTo(1);
                    assertThat(assertThrows(SQLException.class, () -> sql.execute(prefix + "'UNKNOWN',4,5)")).getSQLState()).isEqualTo("23514");
                    assertThat(assertThrows(SQLException.class, () -> sql.execute(prefix + "'CREATE',NULL,NULL)")).getSQLState()).isEqualTo("23505");
                    assertThat(assertThrows(SQLException.class, () -> sql.execute(prefix + "'UPDATE_CLASSIFICATION',3,4)")).getSQLState()).isEqualTo("23505");
                    assertThat(assertThrows(SQLException.class, () -> sql.execute(prefix + "'UPDATE_CLASSIFICATION',4,6)")).getSQLState()).isEqualTo("23514");
                } finally { connection.setSchema(original); }
            }
        } finally {
            // Only the validated UUID schema created above on the exact disposable database.
            try (var connection = dataSource.getConnection(); var sql = connection.createStatement()) {
                sql.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
            }
        }
    }
}
