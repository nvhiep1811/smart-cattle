package com.smartcattle.core_service.integration.foundation;

import com.smartcattle.core_service.testsupport.database.DedicatedTestDatabase;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Frozen pre-merge SQL exercises a real upgrade, not a fresh database using rewritten history. */
class SupportTicketUpgradeRegressionTest {
    @TempDir Path oldMigrations;
    private final String schema = "support_upgrade_" + UUID.randomUUID().toString().replace("-", "");
    private DriverManagerDataSource root;
    private JdbcTemplate jdbc;

    @AfterEach void removeOwnedSchema() {
        if (root != null) {
            assertThat(schema).matches("support_upgrade_[a-f0-9]{32}");
            new JdbcTemplate(root).execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    @Test void upgradesOriginalHistoryWithoutRepairOrInventingResolutionTimes() throws Exception {
        initializeOriginalHistory();
        var checksums = jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history WHERE version IN ('30','32') ORDER BY version");
        UUID user = UUID.randomUUID(), farm = UUID.randomUUID(), resolved = UUID.randomUUID(), closed = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,username,email,password) VALUES (?,?,?,'fixture')", user, "u_" + user, user + "@example.test");
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Upgrade fixture')", farm);
        Instant changedAt = Instant.parse("2025-01-02T03:04:05Z");
        for (var item : new Object[][]{{resolved, "RESOLVED"}, {closed, "CLOSED"}}) {
            jdbc.update("""
                    INSERT INTO support_tickets(id,farm_id,created_by,title,content,category,priority,status,version,updated_at)
                    VALUES (?,?,?,'Keep title','Keep content','OTHER','NORMAL',?,7,?)
                    """, item[0], farm, user, item[1], Timestamp.from(changedAt));
        }

        assertThatCode(() -> current().migrate()).as("Already-applied V30/V32 history must validate without repair").doesNotThrowAnyException();

        assertThat(jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history WHERE version IN ('30','32') ORDER BY version"))
                .isEqualTo(checksums);
        assertThat(jdbc.queryForObject("SELECT content FROM support_tickets WHERE id=?", String.class, resolved)).isEqualTo("Keep content");
        assertThat(jdbc.queryForObject("SELECT version FROM support_tickets WHERE id=?", Long.class, resolved)).isEqualTo(7L);
        assertThat(jdbc.queryForObject("SELECT updated_at FROM support_tickets WHERE id=?", Timestamp.class, resolved).toInstant()).isEqualTo(changedAt);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_tickets WHERE id IN (?,?) AND resolved_at IS NULL AND closed_at IS NULL AND close_reason IS NULL", Integer.class, resolved, closed)).isEqualTo(2);
        assertThatThrownBy(() -> jdbc.update("UPDATE support_tickets SET rating=4 WHERE id=?", closed))
                .as("A rating must not bypass member acceptance through a NULL close reason")
                .isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update("UPDATE support_tickets SET status='CLOSED',closed_at=CURRENT_TIMESTAMP,close_reason='MEMBER_ACCEPTED',rating=4,rating_comment='Good' WHERE id=?", resolved);
        assertThat(jdbc.queryForObject("SELECT rating FROM support_tickets WHERE id=?", Integer.class, resolved)).isEqualTo(4);
        assertThatThrownBy(() -> jdbc.update("UPDATE support_tickets SET rating=6 WHERE id=?", resolved)).isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update("INSERT INTO support_ticket_audit_logs(id,ticket_id,farm_id,actor_id,action,from_version,to_version) VALUES (?,?,?,NULL,'AUTO_CLOSE',7,8)", UUID.randomUUID(), resolved, farm);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO support_ticket_audit_logs(id,ticket_id,farm_id,actor_id,action,from_version,to_version) VALUES (?,?,?,NULL,'REPLY',8,9)", UUID.randomUUID(), resolved, farm))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(current().validateWithResult().validationSuccessful).isTrue();
    }

    @Test void forwardMigrationPreservesResolutionFieldsAlreadyAddedByTheIntermediateSchema() throws Exception {
        initializeOriginalHistory();
        // An operator has reconciled a known intermediate history, but its data must not be reset.
        jdbc.execute("""
                ALTER TABLE support_tickets ADD COLUMN resolved_at TIMESTAMPTZ, ADD COLUMN closed_at TIMESTAMPTZ,
                    ADD COLUMN close_reason VARCHAR(20), ADD COLUMN rating SMALLINT, ADD COLUMN rating_comment VARCHAR(1000)
                """);
        UUID user = UUID.randomUUID(), farm = UUID.randomUUID(), ticket = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,username,email,password) VALUES (?,?,?,'fixture')", user, "u_" + user, user + "@example.test");
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Existing resolution fixture')", farm);
        jdbc.update("""
                INSERT INTO support_tickets(id,farm_id,created_by,title,content,category,priority,status,
                    resolved_at,closed_at,close_reason,rating,rating_comment)
                VALUES (?,?,?,'Keep','Keep','OTHER','NORMAL','CLOSED',
                    '2026-01-01T00:00:00Z','2026-01-02T00:00:00Z','MEMBER_ACCEPTED',5,'Keep rating')
                """, ticket, farm, user);
        current().migrate();
        var resolution = jdbc.queryForMap("SELECT resolved_at,closed_at,close_reason,rating,rating_comment FROM support_tickets WHERE id=?", ticket);
        assertThat(((Timestamp) resolution.get("resolved_at")).toInstant()).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
        assertThat(((Timestamp) resolution.get("closed_at")).toInstant()).isEqualTo(Instant.parse("2026-01-02T00:00:00Z"));
        assertThat(resolution).containsEntry("close_reason", "MEMBER_ACCEPTED").containsEntry("rating_comment", "Keep rating");
        assertThat(((Number) resolution.get("rating")).intValue()).isEqualTo(5);
        assertThat(current().validateWithResult().validationSuccessful).isTrue();
    }

    @Test void knownIntermediateHistoryIsReconciledOnlyWithExplicitOperatorAcknowledgement() throws Exception {
        initializeOriginalHistory();
        jdbc.execute("""
                ALTER TABLE support_tickets ADD COLUMN resolved_at TIMESTAMPTZ, ADD COLUMN closed_at TIMESTAMPTZ,
                    ADD COLUMN close_reason VARCHAR(20), ADD COLUMN rating SMALLINT, ADD COLUMN rating_comment VARCHAR(1000);
                ALTER TABLE support_ticket_audit_logs ALTER COLUMN actor_id DROP NOT NULL;
                UPDATE flyway_schema_history SET checksum=-942929098 WHERE version='30';
                UPDATE flyway_schema_history SET checksum=153920270 WHERE version='32';
                """);
        var otherHistory = jdbc.queryForList("SELECT * FROM flyway_schema_history WHERE version NOT IN ('30','32') ORDER BY installed_rank");
        String recovery = Files.readString(Path.of("../../tools/database/reconcile-support-migration-history.sql"));
        assertThatThrownBy(() -> jdbc.execute(recovery)).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("acknowledgement");
        assertThat(jdbc.queryForObject("SELECT checksum FROM flyway_schema_history WHERE version='30'", Integer.class)).isEqualTo(-942929098);
        recoverHistory(recovery);
        assertThat(jdbc.queryForObject("SELECT checksum FROM flyway_schema_history WHERE version='30'", Integer.class)).isEqualTo(-787932178);
        assertThat(jdbc.queryForObject("SELECT checksum FROM flyway_schema_history WHERE version='32'", Integer.class)).isEqualTo(-997884769);
        assertThat(jdbc.queryForList("SELECT * FROM flyway_schema_history WHERE version NOT IN ('30','32') ORDER BY installed_rank"))
                .isEqualTo(otherHistory);
        current().migrate();
        assertThat(current().validateWithResult().validationSuccessful).isTrue();
    }

    @Test void recoveryRefusesUnknownHistoryAndMissingIntermediateSchemaWithoutPartialUpdates() throws Exception {
        initializeOriginalHistory();
        String recovery = Files.readString(Path.of("../../tools/database/reconcile-support-migration-history.sql"));
        jdbc.update("UPDATE flyway_schema_history SET checksum=-942929098 WHERE version='30'");
        assertThatThrownBy(() -> recoverHistory(recovery)).isInstanceOf(SQLException.class)
                .hasMessageContaining("schema does not match");
        jdbc.update("UPDATE flyway_schema_history SET checksum=123 WHERE version='32'");
        assertThatThrownBy(() -> recoverHistory(recovery)).isInstanceOf(SQLException.class)
                .hasMessageContaining("Unrecognized migration history");
        assertThat(jdbc.queryForObject("SELECT checksum FROM flyway_schema_history WHERE version='30'", Integer.class)).isEqualTo(-942929098);
        assertThat(jdbc.queryForObject("SELECT checksum FROM flyway_schema_history WHERE version='32'", Integer.class)).isEqualTo(123);
    }

    private void recoverHistory(String sql) throws Exception {
        try (var connection = jdbc.getDataSource().getConnection()) {
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement()) {
                statement.execute("SET LOCAL smartcattle.support_history_reconciliation='68c9f4d-v30-v32'");
                statement.execute(sql);
                connection.commit();
            } catch (Exception error) {
                connection.rollback();
                throw error;
            }
        }
    }

    private void initializeOriginalHistory() throws Exception {
        String url = DedicatedTestDatabase.requireConfiguredTarget();
        root = new DriverManagerDataSource(url, System.getenv("SPRING_DATASOURCE_USERNAME"), System.getenv("SPRING_DATASOURCE_PASSWORD"));
        for (var resource : new PathMatchingResourcePatternResolver().getResources("classpath:db/migration/*.sql")) {
            Files.writeString(oldMigrations.resolve(resource.getFilename()), resource.getContentAsString(StandardCharsets.UTF_8));
        }
        for (String name : new String[]{"V30__support_tickets.sql", "V32__support_ticket_classification_audit.sql"}) {
            Files.writeString(oldMigrations.resolve(name), new ClassPathResource("migration-history/pre-platform-admin/" + name).getContentAsString(StandardCharsets.UTF_8));
        }
        Flyway.configure().dataSource(root).schemas(schema).defaultSchema(schema)
                .locations("filesystem:" + oldMigrations).target("124").load().migrate();
        jdbc = new JdbcTemplate(new DriverManagerDataSource(url + "?currentSchema=" + schema,
                System.getenv("SPRING_DATASOURCE_USERNAME"), System.getenv("SPRING_DATASOURCE_PASSWORD")));
    }

    private Flyway current() {
        return Flyway.configure().dataSource(root).schemas(schema).defaultSchema(schema).locations("classpath:db/migration").load();
    }
}
