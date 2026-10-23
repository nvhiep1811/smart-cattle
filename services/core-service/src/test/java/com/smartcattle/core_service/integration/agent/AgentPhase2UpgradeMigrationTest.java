package com.smartcattle.core_service.integration.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
class AgentPhase2UpgradeMigrationTest {
    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate jdbc;
    private String schema;

    @AfterEach
    void removeOwnedTestSchema() {
        if (schema != null && schema.matches("agent_p2_v54_[a-f0-9]{12}")) {
            jdbc.execute("DROP SCHEMA " + schema + " CASCADE");
        }
    }

    @Test
    void databaseAlreadyAtPhase2Version54ReceivesAgentSchema() {
        schema = "agent_p2_v54_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        jdbc.execute("CREATE SCHEMA " + schema);
        jdbc.execute("CREATE TABLE " + schema + ".users (id UUID PRIMARY KEY)");
        jdbc.execute("CREATE TABLE " + schema + ".farms (id UUID PRIMARY KEY)");

        Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                .baselineOnMigrate(true).baselineVersion(MigrationVersion.fromVersion("54"))
                .target(MigrationVersion.fromVersion("55"))
                .locations("classpath:db/migration").load().migrate();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.tables"
                        + " WHERE table_schema=? AND table_name IN"
                        + " ('agent_conversations','agent_messages','agent_action_proposals','agent_action_proposal_events')",
                Integer.class, schema)).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.columns"
                        + " WHERE table_schema=? AND table_name='agent_action_proposals'"
                        + " AND column_name IN ('result_resource_id','executed_at')",
                Integer.class, schema)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.columns"
                        + " WHERE table_schema=? AND table_name='agent_action_proposal_events'"
                        + " AND column_name IN ('failure_code','event_seq')",
                Integer.class, schema)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT version FROM " + schema
                + ".flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1", String.class))
                .isEqualTo("55");
    }
}
