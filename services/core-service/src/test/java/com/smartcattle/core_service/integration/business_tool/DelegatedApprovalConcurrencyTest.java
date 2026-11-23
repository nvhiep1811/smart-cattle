package com.smartcattle.core_service.integration.business_tool;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Actor;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase.Worker;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.RequesterSnapshot;
import com.smartcattle.core_service.domain.business_tool.repository.DelegatedProposalAuthorizationRepository;
import com.smartcattle.core_service.domain.business_tool.repository.DelegatedProposalRepository;
import com.smartcattle.core_service.domain.business_tool.service.DelegatedApprovalFacade;
import com.smartcattle.core_service.domain.business_tool.service.DelegatedApprovalService;
import com.smartcattle.core_service.domain.business_tool.service.HumanApprovalAuthenticationProvider;
import java.sql.Connection;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Comparator;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest(properties = {"app.subscription.entitlements.mode=ENFORCE", "APP_AGENT_ACTIONS_ENABLED=true", "app.mcp.enabled=false",
        "app.approvals.human.enabled=true", "app.approvals.human.origin=https://core.example.test",
        "app.proposals.delegated.creation-enabled=true", "app.proposals.delegated.decisions-enabled=true"})
class DelegatedApprovalConcurrencyTest extends DelegatedProposalTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired HumanApprovalAuthenticationProvider login;
    @Autowired DelegatedApprovalFacade approvals;
    @Autowired DelegatedApprovalService workflow;
    @Autowired DelegatedProposalRepository proposals;
    @Autowired PlatformTransactionManager transactions;
    @MockitoSpyBean DelegatedProposalAuthorizationRepository rights;
    Worker worker;
    UUID proposal;
    UUID targetCattle;
    Authentication owner;
    @BeforeEach void request() throws Exception {
        worker = worker(); UUID cattle = cattle(); targetCattle = cattle;
        proposal = UUID.fromString(call(as(post("/test/delegated/create"), worker.actor()).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("conversationId", worker.conversation(), "toolName", "care_schedule.create", "arguments",
                        Map.of("cattleId", cattle, "taskContent", "Race fixture", "priority", "NORMAL", "durationMinutes", 30,
                                "scheduledAt", LocalDateTime.now().plusDays(5).withNano(0))), 200).at("/data/proposalId").asString());
        String username = jdbc.queryForObject("SELECT username FROM users WHERE id=?", String.class, actor.user());
        owner = inRequest(() -> login.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(username, "StrongPass!123")));
    }
    private <T> T inRequest(Callable<T> action) throws Exception {
        var previous = RequestContextHolder.getRequestAttributes();
        var attributes = new ServletRequestAttributes(new MockHttpServletRequest());
        try { RequestContextHolder.setRequestAttributes(attributes); return action.call(); }
        finally { attributes.requestCompleted(); RequestContextHolder.setRequestAttributes(previous); }
    }
    private String outcome(Runnable action) throws Exception {
        return inRequest(() -> {
            try { action.run(); return "OK"; }
            catch (AppException denied) { return denied.getErrorCode().name(); }
            catch (DataAccessException raw) { return "RAW_DB_FAILURE"; }
        });
    }
    @Test void duplicateConcurrentApprovalsCreateOneResourceAndSuccessEvent() throws Exception {
        var ready = new CountDownLatch(2); var go = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            Callable<String> request = () -> { ready.countDown(); assertThat(go.await(10, TimeUnit.SECONDS)).isTrue(); return outcome(() -> approvals.approve(owner, proposal)); };
            var first = executor.submit(request); var second = executor.submit(request);
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue(); go.countDown();
            assertThat(first.get(15, TimeUnit.SECONDS)).isEqualTo("OK"); assertThat(second.get(15, TimeUnit.SECONDS)).isEqualTo("OK");
        } finally { go.countDown(); }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=? AND event_type='EXEC_OK'", Integer.class, proposal)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=? AND event_type='CONFIRM'", Integer.class, proposal)).isEqualTo(1);
    }
    @Test void approveAndRejectRaceHasExactlyOneDecision() throws Exception {
        var ready = new CountDownLatch(2); var go = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var approve = executor.submit(() -> { ready.countDown(); assertThat(go.await(10, TimeUnit.SECONDS)).isTrue(); return outcome(() -> approvals.approve(owner, proposal)); });
            var reject = executor.submit(() -> { ready.countDown(); assertThat(go.await(10, TimeUnit.SECONDS)).isTrue(); return outcome(() -> workflow.reject(owner, proposal)); });
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue(); go.countDown();
            assertThat(List.of(approve.get(15, TimeUnit.SECONDS), reject.get(15, TimeUnit.SECONDS))).containsExactlyInAnyOrder("OK", "CONFLICT");
        } finally { go.countDown(); }
        String decision = jdbc.queryForObject("SELECT decision FROM business_proposal_delegations WHERE proposal_id=?", String.class, proposal);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isEqualTo(decision.equals("APPROVE") ? 1 : 0);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=? AND event_type IN ('CONFIRM','REJECT')", Integer.class, proposal)).isEqualTo(1);
    }
    @Test void approveAndRealRequesterWithdrawalRaceHasExactlyOneDecision() throws Exception {
        var ready = new CountDownLatch(2); var go = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var approve = executor.submit(() -> { ready.countDown(); assertThat(go.await(10, TimeUnit.SECONDS)).isTrue(); return outcome(() -> approvals.approve(owner, proposal)); });
            var withdraw = executor.submit(() -> {
                ready.countDown(); assertThat(go.await(10, TimeUnit.SECONDS)).isTrue();
                int status = mvc.perform(as(post("/test/delegated/{id}/withdraw", proposal), worker.actor())).andReturn().getResponse().getStatus();
                return status == 200 ? "OK" : status == 409 ? "CONFLICT" : "HTTP_" + status;
            });
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue(); go.countDown();
            assertThat(List.of(approve.get(15, TimeUnit.SECONDS), withdraw.get(15, TimeUnit.SECONDS))).containsExactlyInAnyOrder("OK", "CONFLICT");
        } finally { go.countDown(); }
        String decision = jdbc.queryForObject("SELECT decision FROM business_proposal_delegations WHERE proposal_id=?", String.class, proposal);
        assertThat(decision).isIn("APPROVE", "WITHDRAW");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isEqualTo(decision.equals("APPROVE") ? 1 : 0);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=? AND event_type IN ('CONFIRM','REJECT')", Integer.class, proposal)).isEqualTo(1);
    }
    @Test void bothActorsWorkerFarmUnionIsLockedInOneAscendingSet() throws Exception {
        Actor extraRequesterFarm = owner(), extraOwnerFarm = owner();
        for (var pair : List.of(Map.entry(extraRequesterFarm.farm(), worker.actor().user()), Map.entry(extraOwnerFarm.farm(), actor.user())))
            jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')", UUID.randomUUID(), pair.getKey(), pair.getValue());
        var requester = proposals.requester(proposal);
        var locked = new TransactionTemplate(transactions).execute(status -> rights.lock(requester, actor.user()));
        // PostgreSQL orders UUID bytes unsigned; Java UUID.compareTo uses signed longs.
        assertThat(locked).containsExactlyElementsOf(List.of(actor.farm(), extraRequesterFarm.farm(), extraOwnerFarm.farm()).stream().sorted(Comparator.comparing(UUID::toString)).toList());
    }
    @ParameterizedTest @CsvSource({"REQUESTER_MEMBERSHIP,FORBIDDEN", "REQUESTER_USER,FORBIDDEN", "OWNER_MEMBERSHIP,FORBIDDEN", "OWNER_USER,UNAUTHORIZED"})
    void revocationDuringObservedFarmLockWaitCannotApprove(String mutation, String expected) throws Exception {
        String marker = "delegated-wait-" + UUID.randomUUID(); var entering = new CountDownLatch(1);
        doAnswer(call -> {
            jdbc.queryForObject("SELECT set_config('application_name',?,true)", String.class, marker);
            entering.countDown(); return call.callRealMethod();
        }).when(rights).lock(any(RequesterSnapshot.class), any(UUID.class));
        try (Connection blocker = jdbc.getDataSource().getConnection(); var executor = Executors.newSingleThreadExecutor()) {
            blocker.setAutoCommit(false);
            try {
                try (var lock = blocker.prepareStatement("SELECT id FROM farms WHERE id=? FOR UPDATE")) {
                    lock.setObject(1, actor.farm()); try (var row = lock.executeQuery()) { assertThat(row.next()).isTrue(); }
                }
                var attempt = executor.submit(() -> outcome(() -> approvals.approve(owner, proposal)));
                assertThat(entering.await(10, TimeUnit.SECONDS)).isTrue();
                long until = System.nanoTime() + Duration.ofSeconds(3).toNanos(); boolean observed = false;
                while (System.nanoTime() < until) {
                    observed = Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname=current_database() AND application_name=? AND wait_event_type='Lock')", Boolean.class, marker));
                    if (observed) break;
                    Thread.yield();
                }
                assertThat(observed).as("A real second connection is waiting on this fixture farm lock").isTrue();
                String sql = mutation.endsWith("USER") ? "UPDATE users SET enabled=false,token_version=token_version+1 WHERE id=?"
                        : "UPDATE farm_memberships SET status='DISABLED',version=version+1 WHERE id=?";
                UUID target = mutation.equals("REQUESTER_MEMBERSHIP") ? worker.membership() : mutation.equals("REQUESTER_USER") ? worker.actor().user()
                        : mutation.equals("OWNER_USER") ? actor.user() : jdbc.queryForObject("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?", UUID.class, actor.farm(), actor.user());
                try (var revoke = blocker.prepareStatement(sql)) {
                    revoke.setObject(1, target); assertThat(revoke.executeUpdate()).isEqualTo(1);
                }
                blocker.commit();
                assertThat(attempt.get(15, TimeUnit.SECONDS)).isEqualTo(expected);
            } finally { blocker.rollback(); }
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT decision IS NULL FROM business_proposal_delegations WHERE proposal_id=?", Boolean.class, proposal)).isTrue();
    }
    @Test void requesterVersionChangeAfterDomainWriteIsCaughtBeforeCommit() throws Exception {
        jdbc.execute("""
                CREATE FUNCTION change_delegated_requester_fixture() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN IF OLD.execution_status='NOT_EXECUTED' AND NEW.execution_status='SUCCEEDED' AND NEW.approval_mode='OWNER' THEN
                  UPDATE farm_memberships SET version=version+1 WHERE farm_id=NEW.farm_id AND user_id=NEW.created_by;
                END IF; RETURN NEW; END; $$
                """);
        jdbc.execute("CREATE TRIGGER change_delegated_requester_fixture AFTER UPDATE OF execution_status ON agent_action_proposals FOR EACH ROW EXECUTE FUNCTION change_delegated_requester_fixture()");
        try {
            assertThat(outcome(() -> approvals.approve(owner, proposal))).isEqualTo("FORBIDDEN");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isZero();
            assertThat(jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?", String.class, proposal)).isEqualTo("CONFIRMED_PENDING_EXECUTION");
            assertThat(jdbc.queryForObject("SELECT execution_status FROM agent_action_proposals WHERE id=?", String.class, proposal)).isEqualTo("NOT_EXECUTED");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=? AND event_type='EXEC_OK'", Integer.class, proposal)).isZero();
        } finally {
            jdbc.execute("DROP TRIGGER change_delegated_requester_fixture ON agent_action_proposals"); jdbc.execute("DROP FUNCTION change_delegated_requester_fixture()");
        }
    }
    @Test void lockTimeoutIsRetryableAndDoesNotRecordAnyDecision() throws Exception {
        try (Connection blocker = jdbc.getDataSource().getConnection(); var executor = Executors.newSingleThreadExecutor()) {
            blocker.setAutoCommit(false);
            try {
                try (var lock = blocker.prepareStatement("SELECT id FROM farms WHERE id=? FOR UPDATE")) {
                    lock.setObject(1, actor.farm()); try (var row = lock.executeQuery()) { assertThat(row.next()).isTrue(); }
                }
                var attempt = executor.submit(() -> outcome(() -> workflow.reject(owner, proposal)));
                assertThat(attempt.get(12, TimeUnit.SECONDS)).isEqualTo("SERVICE_UNAVAILABLE");
            } finally { blocker.rollback(); }
        }
        assertThat(jdbc.queryForObject("SELECT decision IS NULL FROM business_proposal_delegations WHERE proposal_id=?", Boolean.class, proposal)).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isZero();
    }
    @Test void expiryAfterSuccessWriteRollsBackAtCommitFence() throws Exception {
        jdbc.execute("""
                CREATE FUNCTION expire_delegated_success_fixture() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN IF OLD.execution_status='NOT_EXECUTED' AND NEW.execution_status='SUCCEEDED' AND NEW.approval_mode='OWNER' THEN
                  UPDATE agent_action_proposals SET expires_at=GREATEST(created_at+interval '1 microsecond',clock_timestamp()-interval '1 microsecond') WHERE id=NEW.id;
                END IF; RETURN NEW; END; $$
                """);
        jdbc.execute("CREATE TRIGGER expire_delegated_success_fixture AFTER UPDATE OF execution_status ON agent_action_proposals FOR EACH ROW EXECUTE FUNCTION expire_delegated_success_fixture()");
        try {
            assertThat(outcome(() -> approvals.approve(owner, proposal))).isEqualTo("CONFLICT");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isZero();
            assertThat(jdbc.queryForObject("SELECT execution_status FROM agent_action_proposals WHERE id=?", String.class, proposal)).isEqualTo("NOT_EXECUTED");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=? AND event_type='EXEC_OK'", Integer.class, proposal)).isZero();
        } finally {
            jdbc.execute("DROP TRIGGER expire_delegated_success_fixture ON agent_action_proposals"); jdbc.execute("DROP FUNCTION expire_delegated_success_fixture()");
        }
    }
    @Test void assignmentChangeAfterActualWriteRollsBackAtCommitFenceAndCanRetry() throws Exception {
        UUID schedule = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO care_schedules(id,farm_id,cattle_id,task_content,scheduled_at,priority,status,assigned_membership_id,created_by)
                VALUES (?,?,?,'Legacy assigned fixture',localtimestamp-interval '2 hours','NORMAL','PLANNED',?,?)
                """, schedule, actor.farm(), targetCattle, worker.membership(), actor.user());
        UUID actual = UUID.fromString(call(as(post("/test/delegated/create"), worker.actor()).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("conversationId", worker.conversation(), "toolName", "care_record.create", "arguments",
                        Map.of("cattleId", targetCattle, "scheduleId", schedule, "performedAt", LocalDateTime.now().minusHours(1).withNano(0),
                                "content", "Fixture report", "result", "Fixture observation")), 200).at("/data/proposalId").asString());
        jdbc.execute("""
                CREATE FUNCTION reassign_delegated_actual_fixture() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN IF OLD.execution_status='NOT_EXECUTED' AND NEW.execution_status='SUCCEEDED' AND NEW.approval_mode='OWNER' AND NEW.tool_name='care_record.create' THEN
                  UPDATE care_schedules SET assigned_membership_id=NULL WHERE farm_id=NEW.farm_id AND id=(NEW.proposed_changes->>'scheduleId')::uuid;
                END IF; RETURN NEW; END; $$
                """);
        jdbc.execute("CREATE TRIGGER reassign_delegated_actual_fixture AFTER UPDATE OF execution_status ON agent_action_proposals FOR EACH ROW EXECUTE FUNCTION reassign_delegated_actual_fixture()");
        try {
            assertThat(outcome(() -> approvals.approve(owner, actual))).isEqualTo("RESOURCE_NOT_FOUND");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM care_records WHERE farm_id=? AND schedule_id=?", Integer.class, actor.farm(), schedule)).isZero();
            assertThat(jdbc.queryForObject("SELECT status FROM care_schedules WHERE id=?", String.class, schedule)).isEqualTo("PLANNED");
            assertThat(jdbc.queryForObject("SELECT assigned_membership_id FROM care_schedules WHERE id=?", UUID.class, schedule)).isEqualTo(worker.membership());
            assertThat(jdbc.queryForObject("SELECT execution_status FROM agent_action_proposals WHERE id=?", String.class, actual)).isEqualTo("NOT_EXECUTED");
        } finally {
            jdbc.execute("DROP TRIGGER reassign_delegated_actual_fixture ON agent_action_proposals"); jdbc.execute("DROP FUNCTION reassign_delegated_actual_fixture()");
        }
        assertThat(outcome(() -> approvals.approve(owner, actual))).isEqualTo("OK");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_records WHERE farm_id=? AND schedule_id=?", Integer.class, actor.farm(), schedule)).isEqualTo(1);
    }
}
