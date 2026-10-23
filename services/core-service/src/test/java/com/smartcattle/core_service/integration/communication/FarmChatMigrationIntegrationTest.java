package com.smartcattle.core_service.integration.communication;

import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class FarmChatMigrationIntegrationTest {
    @Autowired DataSource dataSource;

    @Test
    void migrationPreservesSupportDataAndCreatesFarmChatConstraintsThroughV35() throws Exception {
        try (var connection = dataSource.getConnection()) {
            assertThat(connection.getMetaData().getURL())
                    .matches("jdbc:postgresql://(?:localhost|127\\.0\\.0\\.1)(?::\\d+)?/[^?]+(?:\\?.*)?");
        }

        String schema = "phase2c_farm_chat_migration_" + UUID.randomUUID().toString().replace("-", "");
        UUID owner = UUID.randomUUID();
        UUID worker = UUID.randomUUID();
        UUID farm = UUID.randomUUID();
        UUID ownerMembership = UUID.randomUUID();
        UUID workerMembership = UUID.randomUUID();
        UUID ticket = UUID.randomUUID();
        UUID supportConversation = UUID.randomUUID();
        UUID supportMessage = UUID.randomUUID();

        try {
            Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration").target("34").load().migrate();
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                connection.setSchema(schema);
                statement.execute("INSERT INTO users(id,username,email,password,display_name) VALUES ('" + owner
                        + "','farm_chat_migration_owner','farm_chat_migration_owner@example.test','hash','Owner')");
                statement.execute("INSERT INTO users(id,username,email,password,display_name) VALUES ('" + worker
                        + "','farm_chat_migration_worker','farm_chat_migration_worker@example.test','hash','Worker')");
                statement.execute("INSERT INTO farms(id,name,status) VALUES ('" + farm
                        + "','Farm chat migration farm','ACTIVE')");
                statement.execute("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES ('"
                        + ownerMembership + "','" + farm + "','" + owner + "','FARM_OWNER','ACTIVE')");
                statement.execute("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES ('"
                        + workerMembership + "','" + farm + "','" + worker + "','FIELD_WORKER','ACTIVE')");
                statement.execute("INSERT INTO support_tickets(id,farm_id,created_by,title,content,category,priority) VALUES ('"
                        + ticket + "','" + farm + "','" + owner
                        + "','Existing ticket','Keep this ticket','OTHER','NORMAL')");
                statement.execute("INSERT INTO support_conversations(id,farm_id,opened_by,last_sequence) VALUES ('"
                        + supportConversation + "','" + farm + "','" + owner + "',1)");
                statement.execute("INSERT INTO support_messages(id,conversation_id,sender_user_id,command_scope,command_key,content,sequence) VALUES ('"
                        + supportMessage + "','" + supportConversation + "','" + owner
                        + "','CREATE','existing-support-message','Keep this support message',1)");
            }

            Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration").target("35").load().migrate();

            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                connection.setSchema(schema);
                try (var result = statement.executeQuery("SELECT count(*) FROM support_tickets WHERE id='" + ticket + "'")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getInt(1)).isEqualTo(1);
                }
                try (var result = statement.executeQuery("SELECT count(*) FROM support_messages WHERE id='"
                        + supportMessage + "' AND conversation_id='" + supportConversation + "'")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getInt(1)).isEqualTo(1);
                }
                try (var result = statement.executeQuery("SELECT count(*) FROM information_schema.tables WHERE table_schema='"
                        + schema + "' AND table_name IN ('farm_chat_conversations','farm_chat_members','farm_chat_messages')")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getInt(1)).isEqualTo(3);
                }
                try (var result = statement.executeQuery("SELECT count(*) FROM pg_constraint c "
                        + "JOIN pg_class t ON t.oid=c.conrelid JOIN pg_namespace n ON n.oid=t.relnamespace "
                        + "WHERE n.nspname='" + schema + "' AND t.relname IN "
                        + "('farm_chat_conversations','farm_chat_members','farm_chat_messages') AND c.contype='f'")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getInt(1)).isEqualTo(6);
                }
                try (var result = statement.executeQuery("SELECT count(*) FROM pg_constraint c "
                        + "JOIN pg_class t ON t.oid=c.conrelid JOIN pg_namespace n ON n.oid=t.relnamespace "
                        + "WHERE n.nspname='" + schema + "' AND t.relname IN ('farm_chat_members','farm_chat_messages') "
                        + "AND c.contype='u'")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getInt(1)).isEqualTo(3);
                }
                try (var result = statement.executeQuery("SELECT count(*) FROM pg_constraint c "
                        + "JOIN pg_class t ON t.oid=c.conrelid JOIN pg_namespace n ON n.oid=t.relnamespace "
                        + "WHERE n.nspname='" + schema + "' AND t.relname IN "
                        + "('farm_chat_conversations','farm_chat_messages') AND c.contype='c'")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getInt(1)).isGreaterThanOrEqualTo(8);
                }
                try (var result = statement.executeQuery("SELECT count(*) FROM pg_indexes WHERE schemaname='" + schema
                        + "' AND indexname IN ('uq_farm_chat_direct_pair','idx_farm_chat_conversations_list',"
                        + "'idx_farm_chat_members_lookup','idx_farm_chat_members_list','idx_farm_chat_messages_history')")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getInt(1)).isEqualTo(5);
                }
                try (var result = statement.executeQuery("SELECT indexdef FROM pg_indexes WHERE schemaname='" + schema
                        + "' AND indexname='uq_farm_chat_direct_pair'")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getString(1).toLowerCase())
                            .contains("unique", "farm_id", "direct_pair_key", "where", "conversation_type");
                }
                try (var result = statement.executeQuery("SELECT bool_and(c.confdeltype='a') FROM pg_constraint c "
                        + "JOIN pg_class t ON t.oid=c.conrelid JOIN pg_namespace n ON n.oid=t.relnamespace "
                        + "WHERE n.nspname='" + schema + "' AND t.relname IN "
                        + "('farm_chat_conversations','farm_chat_members','farm_chat_messages') AND c.contype='f'")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getBoolean(1)).isTrue();
                }
                try (var result = statement.executeQuery(
                        "SELECT success FROM flyway_schema_history WHERE version='35'")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getBoolean(1)).isTrue();
                }
            }
        } finally {
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                statement.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
            }
        }
    }
}
