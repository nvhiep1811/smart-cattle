package com.smartcattle.core_service.integration.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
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
class AgentActionExecutionMigrationTest {
    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate jdbc;
    private String schema;

    @AfterEach
    void removeOwnedTestSchema() {
        if (schema != null && schema.matches("agent_exec_mig_[a-f0-9]{12}")) {
            jdbc.execute("DROP SCHEMA " + schema + " CASCADE");
        }
    }

    @Test
    void upgradesConfirmedV50ProposalWithoutChangingItsDeadline() {
        schema = "agent_exec_mig_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        migrateTo(MigrationVersion.fromVersion("50"));

        UUID userId = UUID.randomUUID();
        UUID farmId = UUID.randomUUID();
        UUID conversationId = UUID.randomUUID();
        UUID proposalId = UUID.randomUUID();
        Instant deadline = Instant.parse("2030-10-03T08:30:00Z");
        jdbc.update("INSERT INTO " + schema + ".users(id,username,email,password) VALUES (?,?,?,?)",
                userId, "migration_" + userId, userId + "@example.test", "test-only");
        jdbc.update("INSERT INTO " + schema + ".farms(id,name) VALUES (?,?)", farmId, "migration-test");
        jdbc.update("INSERT INTO " + schema + ".agent_conversations(id,farm_id,created_by) VALUES (?,?,?)",
                conversationId, farmId, userId);
        jdbc.update("INSERT INTO " + schema + ".agent_action_proposals"
                        + "(id,conversation_id,farm_id,created_by,tool_name,target_kind,target_id,"
                        + "proposed_changes,confirmation_status,expires_at)"
                        + " VALUES (?,?,?,?,'care_schedule.create','CATTLE',?,?::jsonb,"
                        + "'CONFIRMED_PENDING_EXECUTION',?)",
                proposalId, conversationId, farmId, userId, UUID.randomUUID(),
                "{\"cattleId\":\"" + UUID.randomUUID() + "\",\"taskContent\":\"Test\","
                        + "\"scheduledAt\":\"2030-10-03T08:30:00\",\"priority\":\"NORMAL\"}",
                Timestamp.from(deadline));
        jdbc.update("INSERT INTO " + schema + ".agent_action_proposal_events"
                + "(id,proposal_id,actor_id,event_type) VALUES (?,?,?,'CONFIRM')",
                UUID.randomUUID(), proposalId, userId);

        migrateTo(null);
        assertThat(jdbc.queryForObject("SELECT execution_status FROM " + schema
                + ".agent_action_proposals WHERE id=?", String.class, proposalId)).isEqualTo("NOT_EXECUTED");
        assertThat(jdbc.queryForObject("SELECT result_resource_id FROM " + schema
                + ".agent_action_proposals WHERE id=?", UUID.class, proposalId)).isNull();
        assertThat(jdbc.queryForObject("SELECT expires_at FROM " + schema
                + ".agent_action_proposals WHERE id=?", Timestamp.class, proposalId).toInstant())
                .isEqualTo(deadline);
        Long oldSequence = jdbc.queryForObject("SELECT event_seq FROM " + schema
                + ".agent_action_proposal_events WHERE proposal_id=?", Long.class, proposalId);
        jdbc.update("INSERT INTO " + schema + ".agent_action_proposal_events"
                + "(id,proposal_id,actor_id,event_type,failure_code) VALUES (?,?,?,'EXEC_FAIL','INVALID_INPUT')",
                UUID.randomUUID(), proposalId, userId);
        Long nextSequence = jdbc.queryForObject("SELECT max(event_seq) FROM " + schema
                + ".agent_action_proposal_events WHERE proposal_id=?", Long.class, proposalId);
        assertThat(nextSequence).isGreaterThan(oldSequence);
    }

    @Test
    void freshSchemaAcceptsSucceededResultAndRejectsMissingResourceId() {
        schema = "agent_exec_mig_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        migrateTo(null);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.columns"
                        + " WHERE table_schema=? AND table_name='agent_action_proposals'"
                        + " AND column_name IN ('result_resource_id','executed_at')", Integer.class, schema))
                .isEqualTo(2);
        UUID userId = UUID.randomUUID();
        UUID farmId = UUID.randomUUID();
        UUID conversationId = UUID.randomUUID();
        UUID proposalId = UUID.randomUUID();
        jdbc.update("INSERT INTO " + schema + ".users(id,username,email,password) VALUES (?,?,?,?)",
                userId, "migration_" + userId, userId + "@example.test", "test-only");
        jdbc.update("INSERT INTO " + schema + ".farms(id,name) VALUES (?,?)", farmId, "migration-test");
        jdbc.update("INSERT INTO " + schema + ".agent_conversations(id,farm_id,created_by) VALUES (?,?,?)",
                conversationId, farmId, userId);
        jdbc.update("INSERT INTO " + schema + ".agent_action_proposals"
                        + "(id,conversation_id,farm_id,created_by,tool_name,target_kind,target_id,proposed_changes)"
                        + " VALUES (?,?,?,?,'care_schedule.create','CATTLE',?,'{}'::jsonb)",
                proposalId, conversationId, farmId, userId, UUID.randomUUID());
        assertThatThrownBy(() -> jdbc.update("UPDATE " + schema
                + ".agent_action_proposals SET execution_status='SUCCEEDED' WHERE id=?", proposalId))
                .hasMessageContaining("agent_action_execution_result_ck");
        UUID careId = UUID.randomUUID();
        jdbc.update("UPDATE " + schema + ".agent_action_proposals SET execution_status='SUCCEEDED',"
                + "result_resource_id=?,executed_at=clock_timestamp() WHERE id=?", careId, proposalId);
        assertThat(jdbc.queryForObject("SELECT result_resource_id FROM " + schema
                + ".agent_action_proposals WHERE id=?", UUID.class, proposalId)).isEqualTo(careId);
    }

    private void migrateTo(MigrationVersion version) {
        var configuration = Flyway.configure().dataSource(dataSource).schemas(schema)
                .defaultSchema(schema).locations("classpath:db/migration");
        if (version != null) configuration.target(version);
        configuration.load().migrate();
    }
}
