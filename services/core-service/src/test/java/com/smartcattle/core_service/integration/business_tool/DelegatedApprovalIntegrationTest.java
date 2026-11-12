package com.smartcattle.core_service.integration.business_tool;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Actor;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase.Worker;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.data.redis.RedisConnectionFailureException;
import com.smartcattle.core_service.domain.business_tool.service.DelegatedApprovalService;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.doThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real source submission, password login and domain executors; TLS transport is separately exercised on loopback. */
@SpringBootTest(properties = {"app.subscription.entitlements.mode=ENFORCE", "APP_AGENT_ACTIONS_ENABLED=true",
        "app.mcp.enabled=false", "app.approvals.human.enabled=true", "app.approvals.human.origin=https://core.example.test",
        "app.proposals.delegated.creation-enabled=true", "app.proposals.delegated.decisions-enabled=true"})
class DelegatedApprovalIntegrationTest extends DelegatedProposalTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    Worker worker;
    UUID target, barn, feed;
    // A full regression shares Redis. Do not compress per-case isolation into only 65,536 IPv4 buckets.
    private final String addressNonce = UUID.randomUUID().toString().replace("-", "");
    private final String testIp = "2001:db8:" + addressNonce.substring(0, 4) + ":" + addressNonce.substring(4, 8)
            + ":" + addressNonce.substring(8, 12) + ":" + addressNonce.substring(12, 16)
            + ":" + addressNonce.substring(16, 20) + ":" + addressNonce.substring(20, 24);
    @Autowired DelegatedApprovalService workflow;
    @MockitoSpyBean StringRedisTemplate redis;
    @BeforeEach void fixtures() throws Exception {
        worker = worker(); target = cattle(); barn = UUID.randomUUID(); feed = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,30,'ACTIVE')", barn, actor.farm(), "Approval " + barn);
        jdbc.update("INSERT INTO feed_types(id,farm_id,name,unit,reference_price,status) VALUES (?,?,?,'kg',12000,'ACTIVE')", feed, actor.farm(), "Approval " + feed);
    }
    private record Browser(MockHttpSession session, CsrfToken csrf) { }
    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(servlet -> {
            servlet.setRemoteAddr(testIp); servlet.setServerName("core.example.test"); servlet.setServerPort(443); servlet.setScheme("https"); servlet.setSecure(true); return servlet;
        }));
    }
    private Browser login(UUID user) throws Exception {
        var page = perform(get("/approvals/login")).andExpect(status().isOk()).andReturn();
        var csrf = (CsrfToken) page.getRequest().getAttribute(CsrfToken.class.getName());
        var session = (MockHttpSession) page.getRequest().getSession();
        String username = jdbc.queryForObject("SELECT username FROM users WHERE id=?", String.class, user);
        var result = perform(post("/approvals/login").session(session).param("_csrf", csrf.getToken())
                .param("username", username).param("password", "StrongPass!123")).andExpect(status().is3xxRedirection()).andReturn();
        session = (MockHttpSession) result.getRequest().getSession(false);
        var current = perform(get("/approvals/login").session(session)).andExpect(status().isOk()).andReturn();
        return new Browser(session, (CsrfToken) current.getRequest().getAttribute(CsrfToken.class.getName()));
    }
    private UUID submit(String tool, Map<String, Object> arguments) throws Exception {
        var response = call(as(post("/test/delegated/create"), worker.actor()).header("Idempotency-Key", UUID.randomUUID()),
                Map.of("conversationId", worker.conversation(), "toolName", tool + ".create", "arguments", arguments), 200);
        return UUID.fromString(response.at("/data/proposalId").asString());
    }
    private void approve(Browser browser, UUID id) throws Exception {
        perform(post("/approvals/delegated/{id}/approve", id).session(browser.session()).param("_csrf", browser.csrf().getToken()))
                .andExpect(status().isSeeOther());
    }
    @ParameterizedTest @CsvSource({"care_schedule,care_schedules", "feeding_schedule,feeding_schedules",
            "vaccination_schedule,vaccination_schedules", "work_task,work_tasks", "sale_plan,sale_plans",
            "care_record,care_records", "feeding_log,daily_feed_logs", "vaccination_record,vaccination_records"})
    void ownerApprovalRecordsAsOwnerWithoutImpersonatingWorker(String tool, String table) throws Exception {
        UUID id = submit(tool, arguments(tool));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE farm_id=?", Integer.class, actor.farm())).isZero();
        var browser = login(actor.user());
        var preview = perform(get("/approvals/delegated/{id}", id).session(browser.session())).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(preview.getContentAsString()).doesNotContain("9000000", "12000", "tokenVersion", worker.conversation().toString());
        assertThat(jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?", String.class, id)).isEqualTo("PENDING");
        approve(browser, id); approve(browser, id); // Lost acknowledgement must not execute twice.
        UUID resource = jdbc.queryForObject("SELECT result_resource_id FROM agent_action_proposals WHERE id=? AND execution_status='SUCCEEDED'", UUID.class, id);
        assertThat(jdbc.queryForObject("SELECT created_by FROM " + table + " WHERE id=? AND farm_id=?", UUID.class, resource, actor.farm())).isEqualTo(actor.user());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE farm_id=?", Integer.class, actor.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT created_by FROM agent_action_proposals WHERE id=?", UUID.class, id)).isEqualTo(worker.actor().user());
        assertThat(jdbc.queryForObject("SELECT approver_id FROM business_proposal_delegations WHERE proposal_id=? AND decision='APPROVE'", UUID.class, id)).isEqualTo(actor.user());
        assertThat(jdbc.queryForList("SELECT actor_id FROM agent_action_proposal_events WHERE proposal_id=? AND event_type IN ('CONFIRM','EXEC_OK') ORDER BY event_type", UUID.class, id))
                .containsExactly(actor.user(), actor.user());
        assertThat(jdbc.queryForObject("SELECT actor_id FROM agent_action_proposal_events WHERE proposal_id=? AND event_type='CREATE'", UUID.class, id)).isEqualTo(worker.actor().user());
        if (tool.equals("vaccination_record")) assertThat(jdbc.queryForObject("SELECT execution_session_id IS NULL FROM vaccination_records WHERE id=?", Boolean.class, resource)).isTrue();
        assertThat(counter("used")).isZero(); verifyNoInteractions(planner, drafts, generator);
    }
    @Test void workerAndOtherFarmOwnerCannotReadOrApproveAndRejectedDecisionCannotExecute() throws Exception {
        UUID id = submit("care_schedule", arguments("care_schedule"));
        for (UUID unauthorized : List.of(worker.actor().user(), owner().user())) {
            var browser = login(unauthorized);
            perform(get("/approvals/delegated/{id}", id).session(browser.session())).andExpect(status().isForbidden());
            perform(post("/approvals/delegated/{id}/approve", id).session(browser.session()).param("_csrf", browser.csrf().getToken()))
                    .andExpect(status().isForbidden());
        }
        var owner = login(actor.user());
        perform(post("/approvals/delegated/{id}/reject", id).session(owner.session()).param("_csrf", owner.csrf().getToken())).andExpect(status().isSeeOther());
        perform(post("/approvals/delegated/{id}/approve", id).session(owner.session()).param("_csrf", owner.csrf().getToken())).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT decision FROM business_proposal_delegations WHERE proposal_id=?", String.class, id)).isEqualTo("REJECT");
    }
    @Test void approveAndRejectShareOneDecisionLimitWithoutWritingAnotherEvent() throws Exception {
        UUID id = submit("care_schedule", arguments("care_schedule")); var owner = login(actor.user());
        String prefix = "human:approval:{human-approval}:DECISION:";
        assertThat(redis.opsForZSet().size(prefix + "actor:" + actor.user())).as("fresh fixture actor bucket").isZero();
        assertThat(redis.opsForZSet().size(prefix + "ip:" + testIp)).as("fresh fixture IP bucket").isZero();
        for (int i = 0; i < 20; i++) {
            String action = i % 2 == 0 ? "reject" : "approve";
            perform(post("/approvals/delegated/{id}/{action}", id, action).session(owner.session()).param("_csrf", owner.csrf().getToken()))
                    .andExpect(i % 2 == 0 ? status().isSeeOther() : status().isConflict());
        }
        perform(post("/approvals/delegated/{id}/approve", id).session(owner.session()).param("_csrf", owner.csrf().getToken()))
                .andExpect(status().isTooManyRequests());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=? AND event_type='REJECT'", Integer.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isZero();
    }
    @Test void readLimitDoesNotMutateThePendingProposal() throws Exception {
        UUID id = submit("care_schedule", arguments("care_schedule")); var owner = login(actor.user());
        for (int i = 0; i < 60; i++) perform(get("/approvals/delegated/{id}", id).session(owner.session())).andExpect(status().isOk());
        perform(get("/approvals/delegated/{id}", id).session(owner.session())).andExpect(status().isTooManyRequests());
        assertThat(jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?", String.class, id)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isZero();
    }
    @Test void redisAdmissionFailureReturnsUnavailableWithoutAnyDecisionOrExecution() throws Exception {
        UUID id = submit("care_schedule", arguments("care_schedule")); var owner = login(actor.user());
        doThrow(new RedisConnectionFailureException("owned admission fixture"))
                .when(redis).execute(any(RedisScript.class), argThat(keys -> !keys.isEmpty() && keys.getFirst().startsWith("human:approval:")), any(Object[].class));
        perform(post("/approvals/delegated/{id}/approve", id).session(owner.session()).param("_csrf", owner.csrf().getToken()))
                .andExpect(status().isServiceUnavailable());
        assertThat(jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?", String.class, id)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isZero();
    }
    @Test void successfulReplayDoesNotRunCreateValidationAgainForACompletedSchedule() throws Exception {
        UUID schedule = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO care_schedules(id,farm_id,cattle_id,task_content,scheduled_at,priority,status,assigned_membership_id,created_by)
                VALUES (?,?,?,'Legacy assigned fixture',localtimestamp-interval '2 hours','NORMAL','PLANNED',?,?)
                """, schedule, actor.farm(), target, worker.membership(), actor.user());
        var arguments = new LinkedHashMap<>(arguments("care_record")); arguments.put("scheduleId", schedule);
        UUID id = submit("care_record", arguments); var owner = login(actor.user());
        approve(owner, id);
        assertThat(jdbc.queryForObject("SELECT status FROM care_schedules WHERE id=?", String.class, schedule)).isEqualTo("COMPLETED");
        approve(owner, id);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_records WHERE farm_id=? AND schedule_id=?", Integer.class, actor.farm(), schedule)).isEqualTo(1);
    }
    @Test void secondOwnerCannotTakeAConfirmedProposalAfterOwnershipTransfer() throws Exception {
        UUID id = submit("care_schedule", arguments("care_schedule")); var owner = login(actor.user());
        // Obtain the actual password-authenticated native token, not a handcrafted Owner principal.
        var security = (SecurityContext) owner.session().getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        assertThat(security).isNotNull(); Authentication authentication = security.getAuthentication();
        var previous = RequestContextHolder.getRequestAttributes();
        var attributes = new ServletRequestAttributes(new MockHttpServletRequest());
        try {
            RequestContextHolder.setRequestAttributes(attributes);
            workflow.confirm(authentication, id);
        } finally {
            attributes.requestCompleted(); RequestContextHolder.setRequestAttributes(previous);
        }
        Actor successor = owner();
        jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER',status='DISABLED',version=version+1 WHERE farm_id=? AND user_id=?", actor.farm(), actor.user());
        jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER',status='DISABLED',version=version+1 WHERE farm_id=? AND user_id=?", successor.farm(), successor.user());
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FARM_OWNER','ACTIVE')", UUID.randomUUID(), actor.farm(), successor.user());
        var newOwner = login(successor.user());
        perform(post("/approvals/delegated/{id}/approve", id).session(newOwner.session()).param("_csrf", newOwner.csrf().getToken())).andExpect(status().isConflict());
        perform(post("/approvals/delegated/{id}/approve", id).session(owner.session()).param("_csrf", owner.csrf().getToken())).andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT approver_id FROM business_proposal_delegations WHERE proposal_id=?", UUID.class, id)).isEqualTo(actor.user());
    }
    @Test void notificationFailureRollsBackExecutionButLeavesConfirmationRetryable() throws Exception {
        UUID id = submit("care_schedule", arguments("care_schedule")); var owner = login(actor.user());
        long changesBefore = jdbc.queryForObject("SELECT count(*) FROM sync_change_logs WHERE farm_id=?", Long.class, actor.farm());
        jdbc.execute("""
                CREATE FUNCTION fail_delegated_success_fixture() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN IF NEW.related_resource_type='DELEGATED_PROPOSAL' AND NEW.delegated_event_key LIKE '%:SUCCEEDED'
                  THEN RAISE EXCEPTION 'owned success inbox fixture failure'; END IF; RETURN NEW; END; $$
                """);
        jdbc.execute("CREATE TRIGGER fail_delegated_success_fixture BEFORE INSERT ON notifications FOR EACH ROW EXECUTE FUNCTION fail_delegated_success_fixture()");
        try {
            perform(post("/approvals/delegated/{id}/approve", id).session(owner.session()).param("_csrf", owner.csrf().getToken())).andExpect(status().isInternalServerError());
            assertThat(jdbc.queryForObject("SELECT confirmation_status FROM agent_action_proposals WHERE id=?", String.class, id)).isEqualTo("CONFIRMED_PENDING_EXECUTION");
            assertThat(jdbc.queryForObject("SELECT execution_status FROM agent_action_proposals WHERE id=?", String.class, id)).isEqualTo("NOT_EXECUTED");
            assertThat(jdbc.queryForObject("SELECT result_resource_id IS NULL FROM agent_action_proposals WHERE id=?", Boolean.class, id)).isTrue();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts WHERE farm_id=? AND command_key=?", Integer.class, actor.farm(), "agent-proposal:" + id)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_change_logs WHERE farm_id=?", Long.class, actor.farm())).isEqualTo(changesBefore);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=? AND event_type='EXEC_OK'", Integer.class, id)).isZero();
        } finally {
            jdbc.execute("DROP TRIGGER fail_delegated_success_fixture ON notifications"); jdbc.execute("DROP FUNCTION fail_delegated_success_fixture()");
        }
        approve(owner, id); approve(owner, id);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts WHERE farm_id=? AND command_key=?", Integer.class, actor.farm(), "agent-proposal:" + id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_change_logs WHERE farm_id=?", Long.class, actor.farm())).isGreaterThan(changesBefore);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=? AND event_type='EXEC_OK'", Integer.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=? AND delegated_event_key=?", Integer.class, actor.farm(), id + ":SUCCEEDED")).isEqualTo(1);
    }
    @Test void pendingWithdrawalIsAttributedToRequesterAndIdempotentAndNotifiesOwner() throws Exception {
        UUID id = submit("care_schedule", arguments("care_schedule"));
        for (int i = 0; i < 2; i++) {
            var response = call(as(post("/test/delegated/{id}/withdraw", id), worker.actor()), null, 200).path("data");
            assertThat(response.path("decision").asString()).isEqualTo("WITHDRAW");
            assertThat(response.path("confirmationStatus").asString()).isEqualTo("REJECTED");
        }
        assertThat(jdbc.queryForObject("SELECT actor_id FROM agent_action_proposal_events WHERE proposal_id=? AND event_type='REJECT'", UUID.class, id)).isEqualTo(worker.actor().user());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT recipient_user_id FROM notifications WHERE farm_id=? AND delegated_event_key=?", UUID.class, actor.farm(), id + ":WITHDRAW")).isEqualTo(actor.user());
        var owner = login(actor.user());
        perform(post("/approvals/delegated/{id}/approve", id).session(owner.session()).param("_csrf", owner.csrf().getToken())).andExpect(status().isConflict());
    }
    @Test void withdrawConflictsWithConfirmedDecisionAndAnotherWorkerCannotWithdraw() throws Exception {
        UUID id = submit("care_schedule", arguments("care_schedule")); Worker other = worker();
        call(as(post("/test/delegated/{id}/withdraw", id), other.actor()), null, 403);
        var owner = login(actor.user()); approve(owner, id);
        call(as(post("/test/delegated/{id}/withdraw", id), worker.actor()), null, 409);
        assertThat(jdbc.queryForObject("SELECT decision FROM business_proposal_delegations WHERE proposal_id=?", String.class, id)).isEqualTo("APPROVE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class, actor.farm())).isEqualTo(1);
    }
    private Map<String, Object> arguments(String tool) {
        LocalDate future = LocalDate.now().plusDays(5); LocalDateTime actual = LocalDateTime.now().minusHours(1).withNano(0);
        var values = new LinkedHashMap<String, Object>();
        switch (tool) {
            case "care_schedule" -> values.putAll(Map.of("cattleId", target, "taskContent", "Inspect cattle", "scheduledAt", future.atTime(9,0), "priority", "NORMAL", "durationMinutes", 30));
            case "feeding_schedule" -> values.putAll(Map.of("barnId", barn, "feedTypeId", feed, "plannedQuantity", 5, "scheduledTime", "09:00:00", "startDate", future, "endDate", future, "frequency", "ONCE", "durationMinutes", 30));
            case "vaccination_schedule" -> values.putAll(Map.of("targetScope", "CATTLE", "cattleIds", List.of(target), "vaccineName", "Fixture vaccine", "preventedDisease", "Fixture disease", "plannedDosage", "2 ml", "scheduledDate", future, "scheduledTime", "09:00:00", "durationMinutes", 30));
            case "work_task" -> values.putAll(Map.of("assignedMembershipId", worker.membership(), "title", "Inspect cattle", "description", "Synthetic task", "scheduledAt", future.atTime(9,0), "busyUntil", future.atTime(9,30), "dueAt", future.atTime(10,0), "priority", "NORMAL"));
            case "sale_plan" -> values.putAll(Map.of("name", "Fixture plan", "expectedSaleDate", future, "items", List.of(Map.of("cattleId", target, "expectedPricePerKg", 60000, "preparationStatus", "PLANNED"))));
            case "care_record" -> values.putAll(Map.of("cattleId", target, "content", "Inspection reported", "result", "Fixture observation", "performedAt", actual));
            case "feeding_log" -> values.putAll(Map.of("barnId", barn, "feedTypeId", feed, "actualQuantity", 5, "fedAt", actual));
            case "vaccination_record" -> values.putAll(Map.of("cattleId", target, "vaccineName", "Fixture vaccine", "dosage", "2 ml", "vaccinatedAt", actual));
            default -> throw new IllegalArgumentException();
        }
        return values;
    }
}
