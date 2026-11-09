package com.smartcattle.core_service.integration.business_tool;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.domain.business_tool.proposal.ProposalRepository;
import com.smartcattle.core_service.domain.business_tool.proposal.ProposalNotFoundException;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;

/** Upgrade a real V106 fixture with legacy Agent data; never migrate a shared/development schema. */
class SharedProposalMigrationIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) {
        SCHEMA.bind(registry); registry.add("spring.flyway.target", () -> "106");
    }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired DataSource dataSource;
    @Autowired ProposalRepository proposals;

    @Override protected UUID createConversationFixture() {
        // Build a V106 row without calling an API compiled against later migrations.
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO agent_conversations(id,farm_id,created_by) VALUES (?,?,?)",id,actor.farm(),actor.user());
        return id;
    }

    @Test void upgradePreservesLegacyAgentRowsAndEnforcesMcpProvenanceAndPayloadImmutability() {
        assertThat(jdbc.queryForObject("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1", String.class)).isEqualTo("106");
        UUID legacy = UUID.randomUUID(), target = UUID.randomUUID();
        String payload = json.writeValueAsString(Map.of("barnId", target, "taskContent", "Legacy fixture only", "priority", "NORMAL",
                "durationMinutes", 30, "scheduledAt", LocalDateTime.now().plusDays(2).withNano(0).toString()));
        jdbc.update("""
                INSERT INTO agent_action_proposals(id,conversation_id,farm_id,created_by,tool_name,target_kind,target_id,proposed_changes)
                VALUES (?,?,?,?,'care_schedule.create','BARN',?,?::jsonb)
                """, legacy, conversation, actor.farm(), actor.user(), target, payload);
        String ownedSchema = jdbc.queryForObject("SELECT current_schema()", String.class);
        assertThat(ownedSchema).matches("agent_quota_it_[a-f0-9]{32}");
        Flyway.configure().dataSource(dataSource).schemas(ownedSchema).defaultSchema(ownedSchema)
                .locations("classpath:db/migration").load().migrate();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM information_schema.columns WHERE table_schema=current_schema()
                  AND table_name='agent_action_proposals' AND column_name='origin'
                """, Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT origin FROM agent_action_proposals WHERE id=?", String.class, legacy)).isEqualTo("INTERNAL_AGENT");
        assertThat(proposals.findOwned(actor.farm(), actor.user(), legacy).conversationId()).isEqualTo(conversation);
        // SQL JSONB rendering is independent of application serialization; compare actual structured values too.
        assertThat(json.readTree(jdbc.queryForObject("SELECT proposed_changes::text FROM agent_action_proposals WHERE id=?", String.class, legacy)))
                .isEqualTo(json.readTree(payload));
        UUID grant = UUID.randomUUID(), request = UUID.randomUUID(), mcp = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO mcp_grants(id,user_id,farm_id,client_id,scopes,user_token_version,created_at,expires_at)
                VALUES (?,?,?,'migration-client','mcp.propose',0,now(),now()+interval '1 day')
                """, grant, actor.user(), actor.farm());
        insertMcp(mcp, target, grant, request, payload);
        assertThatThrownBy(() -> proposals.findOwned(actor.farm(), actor.user(), mcp)).isInstanceOf(ProposalNotFoundException.class);
        assertThatThrownBy(() -> insertMcp(UUID.randomUUID(), target, grant, request, payload)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE agent_action_proposals SET proposed_changes='{}'::jsonb WHERE id=?", mcp)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE agent_action_proposals SET expires_at=now()+interval '1 day' WHERE id=?", mcp)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE agent_action_proposals SET mcp_client_id='different-client' WHERE id=?", mcp)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE agent_action_proposals SET origin='MCP' WHERE id=?", legacy)).isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update("UPDATE agent_action_proposals SET confirmation_status='REJECTED',decided_at=now() WHERE id=?", mcp);
        assertThat(jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?", String.class, mcp)).isEqualTo("REJECTED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Long.class, actor.farm())).isZero();
        assertThat(counter("used")).isZero(); verifyNoInteractions(planner, drafts, generator);
    }
    private void insertMcp(UUID id, UUID target, UUID grant, UUID request, String payload) {
        jdbc.update("""
                INSERT INTO agent_action_proposals(id,conversation_id,farm_id,created_by,tool_name,target_kind,target_id,proposed_changes,
                    origin,mcp_client_id,mcp_grant_id,mcp_idempotency_key,mcp_fingerprint)
                VALUES (?,NULL,?,?,'care_schedule.create','BARN',?,?::jsonb,'MCP','migration-client',?,?,?)
                """, id, actor.farm(), actor.user(), target, payload, grant, request, "a".repeat(64));
    }
}
