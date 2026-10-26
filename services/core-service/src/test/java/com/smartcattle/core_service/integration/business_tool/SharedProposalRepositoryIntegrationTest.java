package com.smartcattle.core_service.integration.business_tool;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.domain.business_tool.execution.BusinessActionRegistry;

import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionCommand;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.CreateRequest;
import com.smartcattle.core_service.domain.business_tool.proposal.ProposalRepository;
import com.smartcattle.core_service.domain.business_tool.api.ValidatedAction;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Context;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import java.time.LocalDateTime;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;

/** Shared storage only; this does not claim that the MCP adapter/approval workflow is complete. */
class SharedProposalRepositoryIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired ProposalRepository proposals;
    @Autowired ApplicationContext application;

    @Test void historicalToolBeanNamesRemainResolvableAfterOwnershipMoves() {
        for (String name : new String[] {"agentActionProposalRepository", "agentActionProposalInput",
                "agentActionToolRegistry", "agentScheduleActionTools", "agentActualRecordTools",
                "agentSalePlanActionTool", "agentCattleActionTools", "agentReadTools",
                "agentOperationsReadTools", "agentCatalogReadTools", "agentFarmReportReadTools"}) {
            assertThat(application.containsBean(name)).as("Historical injectable bean %s", name).isTrue();
            assertThat(application.getBean(name)).isNotNull();
        }
        assertThat(application.getBean("agentActionProposalRepository")).isSameAs(proposals);
    }

    @Test void sameScopedRequestReusesOneConversationFreeProposalAndChangedPayloadConflicts() {
        UUID grant = UUID.randomUUID(), request = UUID.randomUUID(), target = UUID.randomUUID();
        var context = new Context(actor.user(), actor.farm(), "repository-fixture-client", Set.of("mcp.propose"));
        jdbc.update("""
                INSERT INTO mcp_grants(id,user_id,farm_id,client_id,scopes,user_token_version,created_at,expires_at)
                VALUES (?,?,?,'repository-fixture-client','mcp.propose',0,now(),now()+interval '1 day')
                """, grant, actor.user(), actor.farm());
        var payload = new CreateRequest(target, null, "Fixture only", LocalDateTime.now().plusDays(2).withNano(0), Priority.NORMAL, null, 30);
        var action = new ValidatedAction(new BusinessActionCommand.CareSchedule(payload), "BARN", target, payload);
        var first = proposals.createMcp(context, grant, "care_schedule.create", action, request, "a".repeat(64));
        var replay = proposals.createMcp(context, grant, "care_schedule.create", action, request, "a".repeat(64));
        assertThat(replay.proposal().id()).isEqualTo(first.proposal().id());
        assertThat(first.proposal().conversationId()).isNull();
        assertThat(first.proposal().confirmationStatus()).isEqualTo("PENDING");
        assertThat(first.proposal().executionStatus()).isEqualTo("NOT_EXECUTED");
        assertThat(first.grantId()).isEqualTo(grant);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=?", Long.class, first.proposal().id())).isEqualTo(1);
        assertThatThrownBy(() -> proposals.createMcp(context, grant, "care_schedule.create", action, request, "b".repeat(64)))
                .isInstanceOfSatisfying(AppException.class, failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        var foreign = new Context(UUID.randomUUID(), actor.farm(), context.clientId(), context.scopes());
        assertThatThrownBy(() -> proposals.createMcp(foreign, grant, "care_schedule.create", action, UUID.randomUUID(), "a".repeat(64)))
                .isInstanceOf(AppException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE origin='MCP' AND created_by=?", Long.class, actor.user())).isEqualTo(1);
        assertThat(counter("used")).isZero(); verifyNoInteractions(planner, drafts, generator);
    }
}
