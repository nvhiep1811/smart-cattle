package com.smartcattle.core_service.integration.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.smartcattle.core_service.domain.business_tool.proposal.ProposalRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class AgentActionProposalRepositoryExecutionTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired ProposalRepository proposals;

    @Test
    void readsCommittedResourceAndMostRecentlyInsertedAuditEvent() {
        UUID userId = UUID.randomUUID();
        UUID farmId = UUID.randomUUID();
        UUID conversationId = UUID.randomUUID();
        UUID proposalId = UUID.randomUUID();
        UUID resultId = UUID.randomUUID();
        UUID firstEvent = UUID.randomUUID();
        UUID latestEvent = UUID.randomUUID();
        Instant executionTime = Instant.parse("2026-09-25T05:00:00Z");

        jdbc.update("INSERT INTO users(id,username,email,password) VALUES (?,?,?,?)",
                userId, "repo_" + userId, userId + "@example.test", "test-only");
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,?)", farmId, "repo-test");
        jdbc.update("INSERT INTO agent_conversations(id,farm_id,created_by) VALUES (?,?,?)",
                conversationId, farmId, userId);
        jdbc.update("INSERT INTO agent_action_proposals"
                        + "(id,conversation_id,farm_id,created_by,tool_name,target_kind,target_id,"
                        + "proposed_changes,confirmation_status,execution_status,result_resource_id,executed_at)"
                        + " VALUES (?,?,?,?,'care_schedule.create','CATTLE',?,?::jsonb,"
                        + "'CONFIRMED_PENDING_EXECUTION','SUCCEEDED',?,?)",
                proposalId, conversationId, farmId, userId, UUID.randomUUID(),
                "{\"cattleId\":\"" + UUID.randomUUID() + "\",\"taskContent\":\"Test\","
                        + "\"scheduledAt\":\"2030-10-03T08:30:00\",\"priority\":\"NORMAL\"}",
                resultId, Timestamp.from(executionTime));
        jdbc.update("INSERT INTO agent_action_proposal_events"
                        + "(id,proposal_id,actor_id,event_type,created_at) VALUES (?,?,?,'CONFIRM',?)",
                firstEvent, proposalId, userId, Timestamp.from(executionTime));
        jdbc.update("INSERT INTO agent_action_proposal_events"
                        + "(id,proposal_id,actor_id,event_type,created_at) VALUES (?,?,?,'EXEC_OK',?)",
                latestEvent, proposalId, userId, Timestamp.from(executionTime));

        var row = proposals.findOwned(farmId, userId, proposalId);
        assertThat(row.executionStatus()).isEqualTo("SUCCEEDED");
        assertThat(row.resultResourceId()).isEqualTo(resultId);
        assertThat(row.executedAt()).isEqualTo(executionTime);
        assertThat(row.auditReference()).isEqualTo(latestEvent);
    }
}
