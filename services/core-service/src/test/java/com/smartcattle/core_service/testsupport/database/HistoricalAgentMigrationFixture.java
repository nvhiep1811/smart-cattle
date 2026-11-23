package com.smartcattle.core_service.testsupport.database;

import com.smartcattle.core_service.domain.business_tool.proposal.ActionPayloadCodec;
import com.smartcattle.core_service.domain.business_tool.proposal.ProposalRepository;
import java.sql.Connection;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** Historical DDL is tested through JDBC, never booting current JPA entities on an old schema. */
public abstract class HistoricalAgentMigrationFixture {
    private final String schema = "agent_quota_it_" + UUID.randomUUID().toString().replace("-", "");
    private DriverManagerDataSource database;
    private Connection connection;
    protected DataSource dataSource;
    protected DataSource source;
    protected JdbcTemplate jdbc;
    protected final JsonMapper json = JsonMapper.builder().build();
    protected ProposalRepository proposals;
    protected Actor actor;
    protected UUID conversation;
    protected record Actor(UUID user, UUID farm) { }
    protected abstract String historicalVersion();

    @BeforeEach final void prepareHistoricalSchema() throws Exception {
        database = new DriverManagerDataSource(DedicatedTestDatabase.requireConfiguredTarget(),
                System.getenv("SPRING_DATASOURCE_USERNAME"), System.getenv("SPRING_DATASOURCE_PASSWORD"));
        Flyway.configure().dataSource(database).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration").target(historicalVersion()).load().migrate();
        connection = database.getConnection();
        connection.setSchema(schema);
        dataSource = new SingleConnectionDataSource(connection, true);
        source = dataSource;
        jdbc = new JdbcTemplate(dataSource);
        proposals = new ProposalRepository(jdbc, json, new ActionPayloadCodec(json));
        actor = new Actor(UUID.randomUUID(), UUID.randomUUID());
        jdbc.update("INSERT INTO users(id,username,email,password,enabled,email_verified) VALUES (?,?,?,'historical-fixture',true,true)",
                actor.user(), "legacy_" + actor.user(), actor.user() + "@example.test");
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Historical fixture')", actor.farm());
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",
                UUID.randomUUID(), actor.farm(), actor.user());
        conversation = UUID.randomUUID();
        jdbc.update("INSERT INTO agent_conversations(id,farm_id,created_by) VALUES (?,?,?)", conversation, actor.farm(), actor.user());
    }

    @AfterEach final void dropOnlyOwnedHistoricalSchema() throws Exception {
        try {
            if (connection != null) connection.close();
        } finally {
            if (database != null) {
                assertThat(schema).matches("agent_quota_it_[a-f0-9]{32}");
                var cleanup = new JdbcTemplate(database);
                assertThat(cleanup.queryForObject("SELECT current_database()", String.class)).isEqualTo("smartcattle_test");
                cleanup.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
            }
        }
    }
}
