package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Agent REST compatibility and entitlement fences, without shared legacy verification schemas. */
class AgentSharedProposalLifecycleIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry properties) { SCHEMA.bind(properties); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    private JsonNode proposal() throws Exception {
        String cattle = call(as(post("/cattle"), actor).header("Idempotency-Key", UUID.randomUUID()), Map.of(
                "code", "AGENT-SHARED-" + UUID.randomUUID(), "breed", "Brahman", "sex", "FEMALE", "birthDate", "2024-01-01",
                "source", "Fixture", "entryDate", "2026-01-01", "purchasePrice", 1000, "initialWeightKg", 200, "initialHealthStatus", "Normal"), 201).at("/data/id").asString();
        return call(as(post("/agent/conversations/{id}/action-proposals", conversation), actor), Map.of("cattleId", cattle,
                "taskContent", "Inspect", "scheduledAt", LocalDateTime.now().plusDays(2).withNano(0).toString(), "priority", "NORMAL", "durationMinutes", 30), 201).path("data");
    }
    @Test void agentContractRealConversationConfirmRejectAndLostAckExecutionStayCompatible() throws Exception {
        var proposal = proposal(); String id = proposal.path("proposalId").asString();
        assertThat(proposal.path("conversationId").asString()).isEqualTo(conversation.toString());
        assertThat(proposal.path("farmId").asString()).isEqualTo(actor.farm().toString());
        assertThat(proposal.path("toolName").asString()).isEqualTo("care_schedule.create");
        assertThat(proposal.path("confirmationStatus").asString()).isEqualTo("PENDING");
        assertThat(proposal.path("executionStatus").asString()).isEqualTo("NOT_EXECUTED");
        assertThat(proposal.has("origin")).isFalse();
        call(as(post("/agent/action-proposals/{id}/execute", id), actor), null, 409);
        for (int i = 0; i < 2; i++) call(as(post("/agent/action-proposals/{id}/confirm", id), actor), null, 200);
        JsonNode result = call(as(post("/agent/action-proposals/{id}/execute", id), actor), null, 200).path("data");
        assertThat(result.path("executionStatus").asString()).isEqualTo("SUCCEEDED");
        assertThat(call(as(post("/agent/action-proposals/{id}/execute", id), actor), null, 200).path("data")).isEqualTo(result);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Long.class, actor.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=?::uuid AND event_type='EXEC_OK'", Long.class, id)).isEqualTo(1);
        String rejected = proposal().path("proposalId").asString();
        for (int i = 0; i < 2; i++) call(as(post("/agent/action-proposals/{id}/reject", rejected), actor), null, 200);
        call(as(post("/agent/action-proposals/{id}/confirm", rejected), actor), null, 409);
        assertThat(counter("used")).isZero();
    }
    @Test void agentStillRequiresAiAgentForConfirmationAndExecutionAfterPolicyDowngrade() throws Exception {
        String confirmed = proposal().path("proposalId").asString();
        call(as(post("/agent/action-proposals/{id}/confirm", confirmed), actor), null, 200);
        String pending = proposal().path("proposalId").asString(); policy(0, false);
        call(as(post("/agent/action-proposals/{id}/confirm", pending), actor), null, 403);
        call(as(post("/agent/action-proposals/{id}/execute", confirmed), actor), null, 403);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Long.class, actor.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=?::uuid AND event_type='EXEC_FAIL'", Long.class, confirmed)).isEqualTo(1);
    }
    @Test void agentConfirmationExpiryStillPersistsExpiryAndCannotExecute() throws Exception {
        String id = proposal().path("proposalId").asString();
        jdbc.update("UPDATE agent_action_proposals SET expires_at=now()-interval '1 second' WHERE id=?::uuid", id);
        call(as(post("/agent/action-proposals/{id}/confirm", id), actor), null, 409);
        assertThat(jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?::uuid", String.class, id)).isEqualTo("EXPIRED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=?::uuid AND event_type='EXPIRE'", Long.class, id)).isEqualTo(1);
        call(as(post("/agent/action-proposals/{id}/execute", id), actor), null, 409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Long.class, actor.farm())).isZero();
    }
}
