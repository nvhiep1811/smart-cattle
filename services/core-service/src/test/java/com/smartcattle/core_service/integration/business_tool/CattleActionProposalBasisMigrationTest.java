package com.smartcattle.core_service.integration.business_tool;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.domain.business_tool.proposal.ProposalRepository;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Upgrade only a generated disposable V109 schema, including legacy decimal/provenance rows. */
class CattleActionProposalBasisMigrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void configure(DynamicPropertyRegistry registry) {
        SCHEMA.bind(registry); registry.add("spring.flyway.target", () -> "109");
    }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired DataSource source;
    @Autowired ProposalRepository proposals;

    @Override protected UUID createConversationFixture() {
        // This fixture deliberately remains on V109/V110 while checking its additive upgrade.
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO agent_conversations(id,farm_id,created_by) VALUES (?,?,?)",id,actor.farm(),actor.user());
        return id;
    }

    @Test void upgradePreservesLegacyPayloadsAndHashesButProtectsNewSelfBasis() {
        String schema = jdbc.queryForObject("SELECT current_schema()", String.class);
        assertThat(schema).matches("agent_quota_it_[a-f0-9]{32}");
        assertThat(jdbc.queryForObject("SELECT max(installed_rank) FROM flyway_schema_history WHERE version='109' AND success", Integer.class)).isNotNull();
        UUID legacy = UUID.randomUUID(), oldMcp = UUID.randomUUID(), grant = UUID.randomUUID(), target = UUID.randomUUID();
        String oldPayload = "{\"barnId\":\"" + target + "\",\"taskContent\":\"Legacy\",\"scheduledAt\":\"2026-10-20T08:00:00\",\"priority\":\"NORMAL\",\"durationMinutes\":30}";
        jdbc.update("""
                INSERT INTO agent_action_proposals(id,conversation_id,farm_id,created_by,tool_name,target_kind,target_id,proposed_changes)
                VALUES (?,?,?,?,'care_schedule.create','BARN',?,?::jsonb)
                """, legacy, conversation, actor.farm(), actor.user(), target, oldPayload);
        jdbc.update("""
                INSERT INTO mcp_grants(id,user_id,farm_id,client_id,scopes,user_token_version,created_at,expires_at)
                VALUES (?,?,?,'basis-upgrade','mcp.propose',0,now(),now()+interval '1 day')
                """, grant, actor.user(), actor.farm());
        String oldSale = "{\"name\":\"Legacy\",\"expectedSaleDate\":\"2026-10-20\",\"items\":[{\"cattleId\":\"" + target
                + "\",\"expectedPricePerKg\":100000000000000.01,\"preparationStatus\":\"READY\"}]}";
        jdbc.update("""
                INSERT INTO agent_action_proposals(id,farm_id,created_by,tool_name,target_kind,target_id,proposed_changes,
                    origin,mcp_client_id,mcp_grant_id,mcp_idempotency_key,mcp_fingerprint)
                VALUES (?,?,?,'sale_plan.create','FARM',?,?::jsonb,'MCP','basis-upgrade',?,?,?)
                """, oldMcp, actor.farm(), actor.user(), actor.farm(), oldSale, grant, UUID.randomUUID(), "a".repeat(64));
        String before = jdbc.queryForObject("SELECT row_to_json(p)::text FROM agent_action_proposals p WHERE id=?", String.class, oldMcp);
        Flyway.configure().dataSource(source).schemas(schema).defaultSchema(schema).locations("classpath:db/migration")
                .target("110").load().migrate();
        var after = json.readTree(jdbc.queryForObject("SELECT row_to_json(p)::text FROM agent_action_proposals p WHERE id=?", String.class, oldMcp));
        assertThat(after.path("execution_basis").isNull()).isTrue();
        ((ObjectNode) after).remove("execution_basis");
        assertThat(after).isEqualTo(json.readTree(before));
        assertThat(proposals.findOwned(actor.farm(), actor.user(), legacy).executionBasis()).isNull();
        assertThat(jdbc.queryForObject("SELECT proposed_changes::text FROM agent_action_proposals WHERE id=?", String.class, legacy))
                .isEqualTo(jdbc.queryForObject("SELECT ?::jsonb::text", String.class, oldPayload));

        String basis = """
                {"schemaVersion":1,"cattleId":"%s","cattleCode":"C001","status":"ACTIVE",
                 "entryDate":"2026-01-01","fromBarnId":null,"movementCount":null}
                """.formatted(target);
        String payload = "{\"cattleId\":\"" + target + "\",\"measuredAt\":\"2026-02-03T08:00:00\",\"weightKg\":234.567}";
        UUID created = insert(target, "growth_record.create", "SELF", basis, payload);
        assertThat(proposals.findOwned(actor.farm(), actor.user(), created).executionBasis().cattleId()).isEqualTo(target);
        assertThatThrownBy(() -> insert(target, "growth_record.create", "OWNER", basis, payload)).isInstanceOf(DataIntegrityViolationException.class);
        for (String invalid : new String[]{null, "{}", basis.replace("\"schemaVersion\":1", "\"schemaVersion\":2"),
                basis.replace(target.toString(), UUID.randomUUID().toString()), basis.replace("\"status\":\"ACTIVE\"", "\"status\":\"SOLD\""),
                basis.replace("\"movementCount\":null", "\"movementCount\":0")}) {
            assertThatThrownBy(() -> insert(target, "growth_record.create", "SELF", invalid, payload)).isInstanceOf(DataIntegrityViolationException.class);
        }
        assertThatThrownBy(() -> jdbc.update("UPDATE agent_action_proposals SET execution_basis=NULL WHERE id=?", created))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE agent_action_proposals SET execution_basis=?::jsonb WHERE id=?", basis.replace("C001", "C002"), created))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE agent_action_proposals SET execution_basis=?::jsonb WHERE id=?", basis, legacy))
                .isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update("UPDATE agent_action_proposals SET confirmation_status='REJECTED',decided_at=now() WHERE id=?", created);
        assertThat(jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?", String.class, created)).isEqualTo("REJECTED");
    }
    private UUID insert(UUID target, String tool, String mode, String basis, String payload) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO agent_action_proposals(id,conversation_id,farm_id,created_by,tool_name,target_kind,target_id,proposed_changes,approval_mode,execution_basis)
                VALUES (?,?,?, ?,?,'CATTLE',?,?::jsonb,?,?::jsonb)
                """, id, conversation, actor.farm(), actor.user(), tool, target, payload, mode, basis);
        return id;
    }
}
