package com.smartcattle.core_service.integration.business_tool;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Actor;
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
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Origin;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.RequesterSnapshot;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Stored;
import com.smartcattle.core_service.domain.business_tool.repository.DelegatedProposalAuthorizationRepository;
import com.smartcattle.core_service.domain.business_tool.repository.DelegatedProposalRepository;
import com.smartcattle.core_service.domain.business_tool.service.DelegatedProposalAuthorization;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.VerifiedToken;
import com.smartcattle.core_service.domain.mcp.service.McpProposalRequester;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;

/** Storage/source provenance only. This is not proof of MCP transport or native Owner approval. */
class DelegatedProposalSourceStorageIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired ProposalRepository roots;
    @Autowired DelegatedProposalRepository delegated;
    @Autowired DelegatedProposalAuthorizationRepository rights;
    @Autowired DelegatedProposalAuthorization authorization;
    @Autowired McpProposalRequester requesterAuthority;
    @Autowired PlatformTransactionManager transactions;

    @Test void mcpBindingPreservesOriginalGrantAndUsesItsEarlierExpiryWithoutSyntheticConversation() throws Exception {
        RequesterSnapshot requester = requester(); UUID key = UUID.randomUUID();
        Stored stored = save(requester, key);
        assertThat(stored.proposal().conversationId()).isNull();
        assertThat(stored.requester().grantId()).isEqualTo(requester.grantId());
        Instant grantExpiry = jdbc.queryForObject("SELECT expires_at FROM mcp_grants WHERE id=?", (row, n) -> row.getTimestamp(1).toInstant(), requester.grantId());
        assertThat(stored.proposal().expiresAt()).isEqualTo(grantExpiry);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isZero();
        assertThat(counter("used")).isZero(); verifyNoInteractions(planner, drafts, generator);
    }

    @Test void sameMcpNamespaceCannotChangeSelfToOwnerEvenThoughFingerprintsAreDifferent() throws Exception {
        RequesterSnapshot requester = requester(); UUID key = UUID.randomUUID();
        var context = new Context(requester.userId(), requester.farmId(), requester.clientId(), Set.of("mcp.propose"));
        var self = roots.createMcp(context, requester.grantId(), "care_schedule.create", action(), key, "b".repeat(64));
        assertThatThrownBy(() -> save(requester, key)).isInstanceOfSatisfying(AppException.class,
                failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(roots.findMcpOwned(context, self.proposal().id()).fingerprint()).isEqualTo("b".repeat(64));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM business_proposal_delegations WHERE farm_id=?", Integer.class, actor.farm())).isZero();
    }

    @Test void replayWithNewGrantNeverRebindsTheOriginalRevokedSource() throws Exception {
        RequesterSnapshot original = requester(); UUID key = UUID.randomUUID();
        Stored stored = save(original, key);
        jdbc.update("UPDATE mcp_grants SET revoked_at=clock_timestamp() WHERE id=?", original.grantId());
        UUID newGrant = grant(original.userId());
        RequesterSnapshot refreshed = new RequesterSnapshot(Origin.MCP, original.farmId(), original.userId(), original.membershipId(),
                original.membershipVersion(), original.tokenVersion(), null, original.clientId(), newGrant);
        Stored replay = new TransactionTemplate(transactions).execute(status -> delegated.replay(refreshed, "care_schedule.create", key).orElseThrow());
        assertThat(replay.proposal().id()).isEqualTo(stored.proposal().id());
        assertThat(replay.requester().grantId()).isEqualTo(original.grantId());
        assertThatThrownBy(() -> rights.requireCurrent(replay.requester())).isInstanceOfSatisfying(AppException.class,
                failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }

    @Test void mcpOffHasNoRequiredOauthBeansAndCannotAuthorizeATokenBinding() throws Exception {
        RequesterSnapshot requester = requester();
        var token = new VerifiedToken(requester.grantId(), requester.userId(), requester.clientId(), Set.of("mcp.propose"), 0);
        assertThatThrownBy(() -> requesterAuthority.require(token)).isInstanceOfSatisfying(AppException.class,
                failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }

    private RequesterSnapshot requester() throws Exception {
        Actor account = owner(); UUID membership = UUID.randomUUID();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')", membership, actor.farm(), account.user());
        return new RequesterSnapshot(Origin.MCP, actor.farm(), account.user(), membership, 0, 0, null, "delegated-source-client", grant(account.user()));
    }
    private UUID grant(UUID user) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO mcp_grants(id,user_id,farm_id,client_id,scopes,user_token_version,created_at,expires_at)
                VALUES (?,?,?,'delegated-source-client','mcp.propose',0,clock_timestamp(),clock_timestamp()+interval '30 minutes')
                """, id, user, actor.farm());
        return id;
    }
    private ValidatedAction action() {
        UUID target = UUID.randomUUID();
        var request = new CreateRequest(null, target, "Storage fixture", LocalDateTime.now().plusDays(5), Priority.NORMAL, null, 30);
        return new ValidatedAction(new BusinessActionCommand.CareSchedule(request), "CATTLE", target, request);
    }
    private Stored save(RequesterSnapshot requester, UUID key) {
        return new TransactionTemplate(transactions).execute(status -> {
            UUID id = roots.createDelegated(requester, "care_schedule.create", action(), key, "a".repeat(64), Duration.ofHours(24));
            delegated.bind(id, requester, key, "a".repeat(64));
            return delegated.find(requester.farmId(), id, false);
        });
    }
}
