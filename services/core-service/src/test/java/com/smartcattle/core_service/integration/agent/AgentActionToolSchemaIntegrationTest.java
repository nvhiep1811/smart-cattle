package com.smartcattle.core_service.integration.agent;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class AgentActionToolSchemaIntegrationTest {
    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate jdbc;
    private String schema;

    @AfterEach
    void removeOnlyOwnedSchema() {
        if (schema != null && schema.matches("agent_tool_mig_[a-f0-9]{12}")) {
            jdbc.execute("DROP SCHEMA " + schema + " CASCADE");
        }
    }

    @Test
    void newToolPayloadAndFarmTargetRoundTripAfterLegacyUpgrade() {
        verifyUpgrade("55");
    }

    @Test
    void newToolPayloadAndFarmTargetRoundTripFromV59() {
        verifyUpgrade("59");
    }

    private void verifyUpgrade(String legacyVersion) {
        newSchema();
        migrateTo(MigrationVersion.fromVersion(legacyVersion));
        Fixture fixture = fixture();
        String careJson = "{\"taskContent\":\"Legacy care\",\"priority\":\"NORMAL\"}";
        UUID careId = insert(fixture, "care_schedule.create", "CATTLE", UUID.randomUUID(), careJson);
        String oldPayload = payload(careId);

        migrateTo(null);
        UUID workId = insert(fixture, "work_task.create", "FARM", fixture.farm(),
                "{\"title\":\"Check fence\"}");

        assertThat(jdbc.queryForObject("SELECT tool_name FROM " + schema
                + ".agent_action_proposals WHERE id=?", String.class, workId)).isEqualTo("work_task.create");
        assertThat(jdbc.queryForObject("SELECT target_kind FROM " + schema
                + ".agent_action_proposals WHERE id=?", String.class, workId)).isEqualTo("FARM");
        assertThat(payload(workId)).contains("Check fence");
        assertThat(payload(careId)).isEqualTo(oldPayload);
    }

    @Test
    void freshSchemaRejectsToolOutsideAllowlist() {
        newSchema();
        migrateTo(null);
        Fixture fixture = fixture();
        assertThatThrownBy(() -> insert(fixture, "payment.charge", "CATTLE", UUID.randomUUID(), "{}"))
                .hasMessageContaining("agent_action_proposals_tool_name_check");
    }

    @Test
    void freshSchemaRetainsPayloadSizeBound() {
        newSchema();
        migrateTo(null);
        Fixture fixture = fixture();
        String oversized = "{\"title\":\"" + "x".repeat(8200) + "\"}";
        assertThatThrownBy(() -> insert(fixture, "work_task.create", "FARM", fixture.farm(), oversized))
                .hasMessageContaining("agent_action_proposals_proposed_changes_check");
    }

    private void newSchema() {
        schema = "agent_tool_mig_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    private void migrateTo(MigrationVersion version) {
        var configuration = Flyway.configure().dataSource(dataSource).schemas(schema)
                .defaultSchema(schema).locations("classpath:db/migration");
        if (version != null) configuration.target(version);
        configuration.load().migrate();
    }

    private Fixture fixture() {
        UUID user = UUID.randomUUID();
        UUID farm = UUID.randomUUID();
        UUID conversation = UUID.randomUUID();
        jdbc.update("INSERT INTO " + schema + ".users(id,username,email,password) VALUES (?,?,?,?)",
                user, "agenttool_" + user, user + "@example.test", "test-only");
        jdbc.update("INSERT INTO " + schema + ".farms(id,name) VALUES (?,?)", farm, "agent tool test");
        jdbc.update("INSERT INTO " + schema
                + ".agent_conversations(id,farm_id,created_by) VALUES (?,?,?)", conversation, farm, user);
        return new Fixture(user, farm, conversation);
    }

    private UUID insert(Fixture fixture, String tool, String targetKind, UUID target, String changes) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO " + schema + ".agent_action_proposals"
                        + "(id,conversation_id,farm_id,created_by,tool_name,target_kind,target_id,proposed_changes)"
                        + " VALUES (?,?,?,?,?,?,?,?::jsonb)", id, fixture.conversation(), fixture.farm(),
                fixture.user(), tool, targetKind, target, changes);
        return id;
    }

    private String payload(UUID id) {
        return jdbc.queryForObject("SELECT proposed_changes::text FROM " + schema
                + ".agent_action_proposals WHERE id=?", String.class, id);
    }

    private record Fixture(UUID user, UUID farm, UUID conversation) { }
}
