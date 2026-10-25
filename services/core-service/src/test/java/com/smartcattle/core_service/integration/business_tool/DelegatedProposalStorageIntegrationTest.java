package com.smartcattle.core_service.integration.business_tool;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Actor;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.domain.business_tool.proposal.ProposalRepository;
import com.smartcattle.core_service.domain.business_tool.proposal.ProposalNotFoundException;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Context;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Final-state constraints are exercised at real transaction commit, never SET CONSTRAINTS alone. */
class DelegatedProposalStorageIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired PlatformTransactionManager transactions;
    @Autowired ProposalRepository proposals;

    @Test void ownerRootRequiresBindingInTheSameTransaction() {
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> tx(() -> root(id, "OWNER", null, null))).isInstanceOf(RuntimeException.class);
        assertThat(count(id)).isZero();
        tx(() -> { root(id, "OWNER", null, null); bind(id, UUID.randomUUID()); });
        assertThat(count(id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM business_proposal_delegations WHERE proposal_id=?", Integer.class, id)).isEqualTo(1);
    }

    @Test void selfCannotHaveBindingAndOwnerModeCannotBeRewritten() {
        UUID self = UUID.randomUUID();
        tx(() -> root(self, "SELF", null, null));
        assertThatThrownBy(() -> tx(() -> bind(self, UUID.randomUUID()))).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE agent_action_proposals SET approval_mode='OWNER' WHERE id=?", self)).isInstanceOf(RuntimeException.class);
    }

    @Test void agentReplayNamespaceRejectsDuplicateKeyButAllowsAnotherConversation() {
        UUID key = UUID.randomUUID(), first = UUID.randomUUID(), duplicate = UUID.randomUUID();
        tx(() -> { root(first, "OWNER", null, null); bind(first, key); });
        assertThatThrownBy(() -> tx(() -> { root(duplicate, "OWNER", null, null); bind(duplicate, key); }))
                .as("Same farm/requester/conversation/tool/key cannot acquire two OWNER proposals")
                .isInstanceOf(RuntimeException.class);
        assertThat(count(duplicate)).isZero();
        UUID otherConversation = UUID.randomUUID(), other = UUID.randomUUID();
        jdbc.update("INSERT INTO agent_conversations(id,farm_id,created_by) VALUES (?,?,?)",
                otherConversation, actor.farm(), actor.user());
        UUID saved = conversation;
        try {
            conversation = otherConversation;
            tx(() -> { root(other, "OWNER", null, null); bind(other, key); });
            assertThat(count(other)).isEqualTo(1);
        } finally { conversation = saved; }
    }

    @Test void legacyAgentReadAndLockNeverResolveOwnerEvenWithFlagsOff() {
        UUID id = UUID.randomUUID();
        tx(() -> { root(id, "OWNER", null, null); bind(id, UUID.randomUUID()); });
        assertThatThrownBy(() -> proposals.findOwned(actor.farm(), actor.user(), id)).isInstanceOf(ProposalNotFoundException.class);
        assertThatThrownBy(() -> tx(() -> proposals.lockOwned(actor.farm(), actor.user(), id))).isInstanceOf(ProposalNotFoundException.class);
    }

    @Test void legacyMcpReadLockAndCreatorLocatorNeverResolveOwner() {
        UUID grant = UUID.randomUUID(), key = UUID.randomUUID(), id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO mcp_grants(id,user_id,farm_id,client_id,scopes,user_token_version,created_at,expires_at)
                VALUES (?,?,?,'delegation-storage-client','mcp.propose',0,now(),now()+interval '2 days')
                """, grant, actor.user(), actor.farm());
        tx(() -> { root(id, "OWNER", grant, key); bind(id, key); });
        var context = new Context(actor.user(), actor.farm(), "delegation-storage-client", Set.of("mcp.propose"));
        assertThatThrownBy(() -> proposals.findMcpOwned(context, id)).isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        assertThatThrownBy(() -> tx(() -> proposals.lockMcpOwned(context, id))).isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        assertThatThrownBy(() -> proposals.findMcpForCreator(actor.user(), id)).isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
    }

    @Test void databaseRejectsInitialOwnerExpiryBeyondTwentyFourHours() {
        UUID base = UUID.randomUUID(), invalid = UUID.randomUUID();
        tx(() -> { root(base, "OWNER", null, null); bind(base, UUID.randomUUID()); });
        violation("23514", () -> tx(() -> {
            jdbc.update("""
                    INSERT INTO agent_action_proposals(id,conversation_id,farm_id,created_by,tool_name,target_kind,target_id,proposed_changes,approval_mode,expires_at)
                    SELECT ?,conversation_id,farm_id,created_by,tool_name,target_kind,target_id,proposed_changes,'OWNER',clock_timestamp()+interval '2 days'
                    FROM agent_action_proposals WHERE id=?
                    """, invalid, base);
            bind(invalid, UUID.randomUUID());
        }));
        assertThat(count(invalid)).isZero();
    }

    @Test void approverMustBindSameFarmAndCannotBeReplacedOrHaveItsDecisionTimeRewritten() throws Exception {
        UUID id = UUID.randomUUID();
        tx(() -> { root(id, "OWNER", null, null); bind(id, UUID.randomUUID()); });
        Actor other = owner();
        UUID foreignMembership = jdbc.queryForObject("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?", UUID.class, other.farm(), other.user());
        violation("23503", () -> tx(() -> approve(id, other.user(), foreignMembership)));
        UUID member = UUID.randomUUID();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')", member, actor.farm(), other.user());
        // Database provenance guard only; real Owner role enforcement is exercised by the service tests.
        tx(() -> approve(id, other.user(), member));
        violation("23514", () -> tx(() -> jdbc.update("UPDATE business_proposal_delegations SET approver_token_version=approver_token_version+1 WHERE proposal_id=?", id)));
        violation("23514", () -> tx(() -> jdbc.update("UPDATE agent_action_proposals SET decided_at=decided_at+interval '1 second' WHERE id=?", id)));
    }

    private void approve(UUID id, UUID owner, UUID member) {
        jdbc.update("UPDATE agent_action_proposals SET confirmation_status='CONFIRMED_PENDING_EXECUTION',decided_at=now() WHERE id=?", id);
        jdbc.update("""
                UPDATE business_proposal_delegations SET decision='APPROVE',decision_actor_id=?,decided_at=now(),
                    approver_id=?,approver_membership_id=?,approver_membership_version=0,approver_token_version=0 WHERE proposal_id=?
                """, owner, owner, member, id);
    }
    private void violation(String state, Runnable action) {
        assertThatThrownBy(action::run).satisfies(failure -> {
            Throwable root = failure;
            while (root.getCause() != null) root = root.getCause();
            assertThat(root).isInstanceOfSatisfying(PSQLException.class, sql -> assertThat(sql.getSQLState()).isEqualTo(state));
        });
    }

    @Test void bindingIdentityPayloadExpiryAndFinalDecisionAreImmutable() {
        UUID id = UUID.randomUUID(), key = UUID.randomUUID();
        tx(() -> { root(id, "OWNER", null, null); bind(id, key); });
        for (String update : new String[] {
                "UPDATE business_proposal_delegations SET requester_membership_version=requester_membership_version+1 WHERE proposal_id=?",
                "UPDATE business_proposal_delegations SET request_fingerprint=repeat('b',64) WHERE proposal_id=?",
                "UPDATE agent_action_proposals SET expires_at=expires_at+interval '1 second' WHERE id=?",
                "UPDATE agent_action_proposals SET proposed_changes='{}'::jsonb WHERE id=?" }) {
            assertThatThrownBy(() -> tx(() -> jdbc.update(update, id))).isInstanceOf(RuntimeException.class);
        }
        assertThatThrownBy(() -> tx(() -> jdbc.update("DELETE FROM business_proposal_delegations WHERE proposal_id=?", id)))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> tx(() -> jdbc.update("UPDATE agent_action_proposals SET confirmation_status='CONFIRMED_PENDING_EXECUTION',decided_at=now() WHERE id=?", id)))
                .isInstanceOf(RuntimeException.class);
        tx(() -> {
            jdbc.update("UPDATE agent_action_proposals SET confirmation_status='REJECTED',decided_at=now() WHERE id=?", id);
            jdbc.update("UPDATE business_proposal_delegations SET decision='WITHDRAW',decision_actor_id=?,decided_at=now() WHERE proposal_id=?", actor.user(), id);
        });
        assertThatThrownBy(() -> tx(() -> jdbc.update("UPDATE business_proposal_delegations SET decision=NULL,decision_actor_id=NULL,decided_at=NULL WHERE proposal_id=?", id)))
                .isInstanceOf(RuntimeException.class);
        assertThat(jdbc.queryForObject("SELECT decision FROM business_proposal_delegations WHERE proposal_id=?", String.class, id)).isEqualTo("WITHDRAW");
    }

    private void root(UUID id, String mode, UUID grant, UUID key) {
        UUID target = UUID.randomUUID();
        String payload = json.writeValueAsString(Map.of("barnId", target, "taskContent", "Storage fixture",
                "priority", "NORMAL", "durationMinutes", 30,
                "scheduledAt", LocalDateTime.now().plusDays(5).withNano(0).toString()));
        if (grant == null) {
            jdbc.update("""
                    INSERT INTO agent_action_proposals(id,conversation_id,farm_id,created_by,tool_name,target_kind,target_id,proposed_changes,approval_mode)
                    VALUES (?,?,?,?,'care_schedule.create','BARN',?,?::jsonb,?)
                    """, id, conversation, actor.farm(), actor.user(), target, payload, mode);
        } else {
            jdbc.update("""
                    INSERT INTO agent_action_proposals(id,conversation_id,farm_id,created_by,tool_name,target_kind,target_id,proposed_changes,
                        approval_mode,origin,mcp_client_id,mcp_grant_id,mcp_idempotency_key,mcp_fingerprint)
                    VALUES (?,NULL,?,?,'care_schedule.create','BARN',?,?::jsonb,?,'MCP','delegation-storage-client',?,?,?)
                    """, id, actor.farm(), actor.user(), target, payload, mode, grant, key, "a".repeat(64));
        }
    }

    private void bind(UUID id, UUID key) {
        jdbc.update("""
                INSERT INTO business_proposal_delegations(proposal_id,farm_id,requester_id,requester_membership_id,
                    requester_membership_version,requester_token_version,request_key,request_fingerprint)
                SELECT ?,m.farm_id,m.user_id,m.id,m.version,u.token_version,?,?
                FROM farm_memberships m JOIN users u ON u.id=m.user_id WHERE m.farm_id=? AND m.user_id=?
                """, id, key, "a".repeat(64), actor.farm(), actor.user());
    }
    private int count(UUID id) { return jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE id=?", Integer.class, id); }
    private void tx(Runnable work) { new TransactionTemplate(transactions).executeWithoutResult(status -> work.run()); }
}
