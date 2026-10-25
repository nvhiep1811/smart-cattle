package com.smartcattle.core_service.integration.support;

import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class SupportConversationMigrationIntegrationTest {
    @Autowired DataSource dataSource;

    @Test void migrationPreservesTicketAndCreatesConversationConstraintsThroughV34() throws Exception {
        try (var connection = dataSource.getConnection()) {
            assertThat(connection.getMetaData().getURL())
                    .matches("jdbc:postgresql://(?:localhost|127\\.0\\.0\\.1)(?::\\d+)?/[^?]+(?:\\?.*)?");
        }
        String schema = "phase2c_conversation_migration_" + UUID.randomUUID().toString().replace("-", "");
        UUID user = UUID.randomUUID();
        UUID farm = UUID.randomUUID();
        UUID ticket = UUID.randomUUID();
        try {
            Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration").target("30").load().migrate();
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                connection.setSchema(schema);
                statement.execute("INSERT INTO users(id,username,email,password) VALUES ('" + user + "','conversation_migration_user','conversation_migration@example.test','hash')");
                statement.execute("INSERT INTO farms(id,name,status) VALUES ('" + farm + "','Conversation migration farm','ACTIVE')");
                statement.execute("INSERT INTO support_tickets(id,farm_id,created_by,title,content,category,priority) VALUES ('"
                        + ticket + "','" + farm + "','" + user + "','Existing ticket','Keep this ticket','OTHER','NORMAL')");
            }
            Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration").target("34").load().migrate();
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                connection.setSchema(schema);
                try (var result = statement.executeQuery("SELECT count(*) FROM support_tickets WHERE id='" + ticket + "'")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getInt(1)).isEqualTo(1);
                }
                try (var result = statement.executeQuery("SELECT count(*) FROM information_schema.tables WHERE table_schema='"
                        + schema + "' AND table_name IN ('support_conversations','support_messages')")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getInt(1)).isEqualTo(2);
                }
                try (var result = statement.executeQuery("SELECT count(*) FROM pg_constraint WHERE connamespace='" + schema
                        + "'::regnamespace AND conrelid='" + schema + ".support_messages'::regclass AND contype='u'")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getInt(1)).isEqualTo(2);
                }
                try (var result = statement.executeQuery("SELECT success FROM flyway_schema_history WHERE version='34'")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getBoolean(1)).isTrue();
                }
            }
        } finally {
            // Exact generated schema only, on the disposable target asserted above.
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                statement.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
            }
        }
    }
}
