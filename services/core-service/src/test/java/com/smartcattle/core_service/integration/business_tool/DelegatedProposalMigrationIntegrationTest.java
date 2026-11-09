package com.smartcattle.core_service.integration.business_tool;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import java.time.LocalDateTime;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/** Proves the actual additive upgrade on an owned V108 schema, not the developer database. */
class DelegatedProposalMigrationIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();

    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) {
        SCHEMA.bind(registry);
        registry.add("spring.flyway.target", () -> "108");
    }

    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Autowired DataSource dataSource;

    @Override protected UUID createConversationFixture() {
        // Build a V108 row, not a current API response before the upgrade under test.
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO agent_conversations(id,farm_id,created_by) VALUES (?,?,?)",id,actor.farm(),actor.user());
        return id;
    }

    @Test void upgradePreservesLegacyCreatorPayloadExpiryAndIntroducesIsolatedOwnerBinding() {
        UUID legacy = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        String payload = json.writeValueAsString(Map.of("barnId", target, "taskContent", "Legacy fixture",
                "priority", "NORMAL", "durationMinutes", 30,
                "scheduledAt", LocalDateTime.now().plusDays(5).withNano(0).toString()));
        jdbc.update("""
                INSERT INTO agent_action_proposals(id,conversation_id,farm_id,created_by,tool_name,target_kind,target_id,proposed_changes)
                VALUES (?,?,?,?,'care_schedule.create','BARN',?,?::jsonb)
                """, legacy, conversation, actor.farm(), actor.user(), target, payload);
        Instant originalExpiry = jdbc.queryForObject("SELECT expires_at FROM agent_action_proposals WHERE id=?",
                (row, n) -> row.getTimestamp(1).toInstant(), legacy);
        UUID grant = UUID.randomUUID(), mcp = UUID.randomUUID(), mcpKey = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO mcp_grants(id,user_id,farm_id,client_id,scopes,user_token_version,created_at,expires_at)
                VALUES (?,?,?,'delegated-upgrade-client','mcp.propose',0,now(),now()+interval '1 day')
                """, grant, actor.user(), actor.farm());
        jdbc.update("""
                INSERT INTO agent_action_proposals(id,conversation_id,farm_id,created_by,tool_name,target_kind,target_id,proposed_changes,
                    origin,mcp_client_id,mcp_grant_id,mcp_idempotency_key,mcp_fingerprint)
                VALUES (?,NULL,?,?,'care_schedule.create','BARN',?,?::jsonb,'MCP','delegated-upgrade-client',?,?,?)
                """, mcp, actor.farm(), actor.user(), target, payload, grant, mcpKey, "b".repeat(64));
        Instant mcpExpiry = jdbc.queryForObject("SELECT expires_at FROM agent_action_proposals WHERE id=?",
                (row, n) -> row.getTimestamp(1).toInstant(), mcp);
        String schema = jdbc.queryForObject("SELECT current_schema()", String.class);
        assertThat(schema).matches("agent_quota_it_[a-f0-9]{32}");
        Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration").load().migrate();

        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM information_schema.columns
                WHERE table_schema=current_schema() AND table_name='agent_action_proposals' AND column_name='approval_mode'
                """, Integer.class)).as("The additive upgrade must separate OWNER proposals from legacy SELF proposals").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT approval_mode FROM agent_action_proposals WHERE id=?", String.class, legacy))
                .isEqualTo("SELF");
        assertThat(jdbc.queryForObject("SELECT created_by FROM agent_action_proposals WHERE id=?", UUID.class, legacy))
                .isEqualTo(actor.user());
        Instant retainedExpiry = jdbc.queryForObject("SELECT expires_at FROM agent_action_proposals WHERE id=?",
                (row, n) -> row.getTimestamp(1).toInstant(), legacy);
        assertThat(retainedExpiry).isEqualTo(originalExpiry);
        assertThat(jdbc.queryForObject("SELECT approval_mode FROM agent_action_proposals WHERE id=?", String.class, mcp)).isEqualTo("SELF");
        assertThat(jdbc.queryForObject("SELECT mcp_fingerprint FROM agent_action_proposals WHERE id=?", String.class, mcp)).isEqualTo("b".repeat(64));
        assertThat(jdbc.queryForObject("SELECT mcp_idempotency_key FROM agent_action_proposals WHERE id=?", UUID.class, mcp)).isEqualTo(mcpKey);
        Instant retainedMcpExpiry = jdbc.queryForObject("SELECT expires_at FROM agent_action_proposals WHERE id=?",
                (row, n) -> row.getTimestamp(1).toInstant(), mcp);
        assertThat(retainedMcpExpiry).isEqualTo(mcpExpiry);
        assertThat(json.readTree(jdbc.queryForObject("SELECT proposed_changes::text FROM agent_action_proposals WHERE id=?", String.class, legacy)))
                .isEqualTo(json.readTree(payload));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM business_proposal_delegations", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isZero();
    }
}
