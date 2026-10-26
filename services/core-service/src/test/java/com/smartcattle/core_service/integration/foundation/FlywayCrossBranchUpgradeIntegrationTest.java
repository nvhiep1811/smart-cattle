package com.smartcattle.core_service.integration.foundation;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Phase 2 (V52–V54) and Phase 3A (V48–V51, V55+) were developed on separate branches. A database that
 * ran Phase 2 first has V54 applied but not V48–V51, which Flyway's default validation rejects, so the
 * app would not start. The app's own Flyway settings must bring such a database up to date.
 */
@SpringBootTest
class FlywayCrossBranchUpgradeIntegrationTest {
    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate jdbc;
    @Autowired Flyway appFlyway;
    @TempDir Path phase2Only;
    private String schema;

    @AfterEach
    void removeOwnedTestSchema() {
        if (schema != null && schema.matches("xbranch_[a-f0-9]{12}")) {
            jdbc.execute("DROP SCHEMA " + schema + " CASCADE");
        }
    }

    @Test
    void databaseThatRanPhase2BeforePhase3aMigratesWithTheAppSettings() throws IOException {
        schema = "xbranch_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        jdbc.execute("CREATE SCHEMA " + schema);
        jdbc.execute("CREATE TABLE " + schema + ".users (id UUID PRIMARY KEY)");
        jdbc.execute("CREATE TABLE " + schema + ".farms (id UUID PRIMARY KEY)");
        // V53 also alters this table; without a stand-in the unqualified name would resolve elsewhere.
        jdbc.execute("CREATE TABLE " + schema + ".subscription_payment_settlements (id UUID PRIMARY KEY)");

        // The Phase 2 branch on its own: baseline at V47, then only V52–V54 are known and applied.
        var resolver = new PathMatchingResourcePatternResolver();
        for (String version : new String[] {"52", "53", "54"}) {
            var found = resolver.getResources("classpath:db/migration/V" + version + "__*.sql");
            assertThat(found).hasSize(1);
            Files.writeString(phase2Only.resolve(found[0].getFilename()), found[0].getContentAsString(StandardCharsets.UTF_8));
        }
        Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                .baselineOnMigrate(true).baselineVersion(MigrationVersion.fromVersion("47"))
                .locations("filesystem:" + phase2Only).load().migrate();
        assertThat(latest()).isEqualTo("54");

        // Then the merged code starts with the app's Flyway configuration.
        Flyway.configure().configuration(appFlyway.getConfiguration())
                .dataSource(dataSource).schemas(schema).defaultSchema(schema)
                .target(MigrationVersion.fromVersion("55"))
                .load().migrate();

        assertThat(latest()).isEqualTo("55");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_schema=? AND table_name IN"
                        + " ('agent_conversations','agent_messages','agent_action_proposals','agent_action_proposal_events')",
                Integer.class, schema)).isEqualTo(4);
        // V48–V51 are recorded as applied, so later validation stays clean.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM " + schema + ".flyway_schema_history"
                + " WHERE success AND version IN ('48','49','50','51')", Integer.class)).isEqualTo(4);
    }

    private String latest() {
        return jdbc.queryForObject("SELECT version FROM " + schema + ".flyway_schema_history"
                + " WHERE success ORDER BY installed_rank DESC LIMIT 1", String.class);
    }
}
