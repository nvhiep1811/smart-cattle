package com.smartcattle.core_service.integration.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftPlanner;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.flyway.default-schema=phase3a2_concurrency_verify",
        "spring.jpa.properties.hibernate.default_schema=phase3a2_concurrency_verify",
        "spring.datasource.hikari.schema=phase3a2_concurrency_verify",
        "APP_AGENT_ACTIONS_ENABLED=true"})
@AutoConfigureMockMvc
class AgentActionProposalConcurrencyTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @MockitoBean(answers = Answers.CALLS_REAL_METHODS) AgentActionDraftPlanner planner;
    private final List<Actor> created = new ArrayList<>();

    record Actor(String token, UUID farmId, UUID userId) { }

    private Actor owner() throws Exception {
        String name = "race_agent_" + UUID.randomUUID().toString().replace("-", "");
        String response = mvc.perform(post("/test/farms")
                        .with(request -> { request.setRemoteAddr(name); return request; })
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("username", name, "email", name + "@example.test",
                                "password", "StrongPass!123", "farmName", name))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        JsonNode data = json.readTree(response).path("data");
        Actor actor = new Actor(data.path("token").asText(),
                UUID.fromString(data.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(data.at("/user/id").asText()));
        created.add(actor);
        return actor;
    }

    @AfterEach
    void cleanupOnlyOwnedFixtures() {
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class))
                .isEqualTo("phase3a2_concurrency_verify");
        new TransactionTemplate(transactions).executeWithoutResult(transaction -> {
            for (Actor actor : created) {
                UUID farmId = actor.farmId();
                jdbc.update("DELETE FROM agent_action_proposal_events WHERE proposal_id IN "
                        + "(SELECT id FROM agent_action_proposals WHERE farm_id=?)", farmId);
                jdbc.update("DELETE FROM agent_action_proposals WHERE farm_id=?", farmId);
                jdbc.update("DELETE FROM agent_messages WHERE farm_id=?", farmId);
                jdbc.update("DELETE FROM agent_conversations WHERE farm_id=?", farmId);
                jdbc.update("UPDATE work_tasks SET time_slot_id=NULL,execution_round_id=NULL,planned_starts_at=NULL,planned_ends_at=NULL,timing_state='UNSCHEDULED' WHERE farm_id=?", farmId);
                for(String table:List.of("work_time_slots","work_time_plan_history","work_time_plans","work_execution_rounds"))
                    jdbc.update("DELETE FROM "+table+" WHERE farm_id=?",farmId);
                jdbc.update("DELETE FROM work_tasks WHERE farm_id=?", farmId);
                jdbc.update("DELETE FROM care_schedules WHERE farm_id=?", farmId);
                jdbc.update("DELETE FROM sale_plan_items WHERE farm_id=?", farmId);
                jdbc.update("DELETE FROM sale_plans WHERE farm_id=?", farmId);
                for (String table : List.of("farm_ai_operations", "farm_ai_usage_buckets",
                        "feed_completeness_confirmations", "batch_feed_revisions",
                        "cattle_batch_memberships", "operations_audit_logs", "expense_records",
                        "cattle_command_receipts", "cattle_audit_logs", "growth_records",
                        "cattle_movement_records", "cattle_intake_records", "cattle", "barns",
                        "production_batches", "farm_subscriptions", "farm_memberships")) {
                    jdbc.update("DELETE FROM " + table + " WHERE farm_id=?", farmId);
                }
                jdbc.update("DELETE FROM sync_change_logs WHERE farm_id=?", farmId);
                jdbc.update("DELETE FROM sync_farm_counters WHERE farm_id=?", farmId);
                jdbc.update("DELETE FROM farms WHERE id=?", farmId);
                jdbc.update("DELETE FROM users WHERE id=?", actor.userId());
            }
        });
    }

    private UUID confirmedCareProposal(Actor actor) throws Exception {
        String cattleResponse = mvc.perform(post("/cattle")
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("code", "EXEC-" + UUID.randomUUID(),
                                "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01",
                                "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000,
                                "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID cattleId = UUID.fromString(json.readTree(cattleResponse).at("/data/id").asText());
        String conversation = mvc.perform(post("/agent/conversations")
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String conversationId = json.readTree(conversation).at("/data/id").asText();
        String proposal = mvc.perform(post("/agent/conversations/" + conversationId + "/action-proposals")
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("cattleId", cattleId, "taskContent", "Kiểm tra",
                                "scheduledAt", LocalDateTime.now().plusDays(2).withNano(0).toString(), "priority", "NORMAL", "durationMinutes", 30))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID proposalId = UUID.fromString(json.readTree(proposal).at("/data/proposalId").asText());
        mvc.perform(post("/agent/action-proposals/" + proposalId + "/confirm")
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isOk());
        return proposalId;
    }

    @Test
    void concurrentExecutionCreatesOneScheduleAndOneSuccessEvent() throws Exception {
        Actor actor = owner();
        UUID proposalId = confirmedCareProposal(actor);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> call = () -> {
                ready.countDown();
                assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                return mvc.perform(post("/agent/action-proposals/" + proposalId + "/execute")
                                .with(request -> { request.setRemoteAddr(Thread.currentThread().getName());
                                    return request; })
                                .header("Authorization", "Bearer " + actor.token())
                                .header("X-Farm-Id", actor.farmId()))
                        .andReturn().getResponse().getStatus();
            };
            Future<Integer> first = pool.submit(call);
            Future<Integer> second = pool.submit(call);
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(first.get(30, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(second.get(30, TimeUnit.SECONDS)).isEqualTo(200);
        } finally {
            start.countDown();
            pool.shutdownNow();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?",
                Integer.class, actor.farmId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts "
                + "WHERE farm_id=? AND command_key=?", Integer.class, actor.farmId(),
                "agent-proposal:" + proposalId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events "
                + "WHERE proposal_id=? AND event_type='EXEC_OK'", Integer.class, proposalId)).isEqualTo(1);
    }

    @Test
    void concurrentSalePlanExecutionCreatesOnePlanAndRetryReturnsSameResult() throws Exception {
        Actor actor = owner();
        String conversation = mvc.perform(post("/agent/conversations")
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID conversationId = UUID.fromString(json.readTree(conversation).at("/data/id").asText());
        LocalDate date = LocalDate.now().plusDays(15);
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "sale_plan.create", json.readTree(json.writeValueAsString(Map.of(
                        "name", "Đợt D", "expectedSaleDate", date.toString(), "items", List.of())))));
        String proposal = mvc.perform(post("/agent/conversations/{id}/action-drafts", conversationId)
                        .header("Idempotency-Key", AgentRetryTestFixtures.key())
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("content",
                                "Lập kế hoạch xuất bán Đợt D ngày " + date + " chưa chọn bò"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID proposalId = UUID.fromString(json.readTree(proposal).at("/data/proposal/proposalId").asText());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sale_plans WHERE farm_id=?", Integer.class,
                actor.farmId())).isZero();
        mvc.perform(post("/agent/action-proposals/{id}/confirm", proposalId)
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isOk());

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> call = () -> {
                ready.countDown();
                assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                return mvc.perform(post("/agent/action-proposals/{id}/execute", proposalId)
                                .with(request -> { request.setRemoteAddr(Thread.currentThread().getName());
                                    return request; })
                                .header("Authorization", "Bearer " + actor.token())
                                .header("X-Farm-Id", actor.farmId()))
                        .andReturn().getResponse().getStatus();
            };
            Future<Integer> first = pool.submit(call);
            Future<Integer> second = pool.submit(call);
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(first.get(30, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(second.get(30, TimeUnit.SECONDS)).isEqualTo(200);
        } finally {
            start.countDown();
            pool.shutdownNow();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
        String retry = mvc.perform(post("/agent/action-proposals/{id}/execute", proposalId)
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        UUID resultId = UUID.fromString(json.readTree(retry).at("/data/executionResult/resourceId").asText());
        assertThat(jdbc.queryForObject("SELECT id FROM sale_plans WHERE farm_id=?", UUID.class,
                actor.farmId())).isEqualTo(resultId);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sale_plans WHERE farm_id=?", Integer.class,
                actor.farmId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts "
                + "WHERE farm_id=? AND command_key=?", Integer.class, actor.farmId(),
                "agent-proposal:" + proposalId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events "
                + "WHERE proposal_id=? AND event_type='EXEC_OK'", Integer.class, proposalId)).isEqualTo(1);
    }

    @Test
    void expiredConfirmedProposalHasOneTerminalAuditAndNoCareSideEffect() throws Exception {
        Actor actor = owner();
        UUID proposalId = confirmedCareProposal(actor);
        jdbc.update("UPDATE agent_action_proposals SET expires_at=clock_timestamp()-interval '1 second' "
                + "WHERE id=?", proposalId);
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(post("/agent/action-proposals/" + proposalId + "/execute")
                            .with(request -> { request.setRemoteAddr("expiry-" + UUID.randomUUID());
                                return request; })
                            .header("Authorization", "Bearer " + actor.token())
                            .header("X-Farm-Id", actor.farmId()))
                    .andExpect(status().isConflict());
        }
        assertThat(jdbc.queryForObject("SELECT execution_status FROM agent_action_proposals WHERE id=?",
                String.class, proposalId)).isEqualTo("EXPIRED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events "
                + "WHERE proposal_id=? AND event_type='EXEC_EXPIRE'", Integer.class, proposalId)).isEqualTo(1);
        String current = mvc.perform(get("/agent/action-proposals/" + proposalId)
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(current).at("/data/executionStatus").asText()).isEqualTo("EXPIRED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?",
                Integer.class, actor.farmId())).isZero();
    }

    @Test
    void invalidatedTargetRecordsSanitizedFailureAndCanRetryBeforeExpiry() throws Exception {
        Actor actor = owner();
        UUID proposalId = confirmedCareProposal(actor);
        UUID cattleId = jdbc.queryForObject("SELECT target_id FROM agent_action_proposals WHERE id=?",
                UUID.class, proposalId);
        jdbc.update("UPDATE cattle SET status='SOLD' WHERE id=? AND farm_id=?", cattleId, actor.farmId());

        mvc.perform(post("/agent/action-proposals/" + proposalId + "/execute")
                        .with(request -> { request.setRemoteAddr("failed-exec-" + UUID.randomUUID());
                            return request; })
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT execution_status FROM agent_action_proposals WHERE id=?",
                String.class, proposalId)).isEqualTo("NOT_EXECUTED");
        assertThat(jdbc.queryForObject("SELECT failure_code FROM agent_action_proposal_events "
                + "WHERE proposal_id=? AND event_type='EXEC_FAIL'", String.class, proposalId))
                .isEqualTo("CONFLICT");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?",
                Integer.class, actor.farmId())).isZero();

        jdbc.update("UPDATE cattle SET status='ACTIVE' WHERE id=? AND farm_id=?", cattleId, actor.farmId());
        mvc.perform(post("/agent/action-proposals/" + proposalId + "/execute")
                        .with(request -> { request.setRemoteAddr("retry-exec-" + UUID.randomUUID());
                            return request; })
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?",
                Integer.class, actor.farmId())).isEqualTo(1);
    }

    @Test
    void deadlineAfterCareWriteRollsBackAllDomainSideEffects() throws Exception {
        Actor actor = owner();
        UUID proposalId = confirmedCareProposal(actor);
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class))
                .isEqualTo("phase3a2_concurrency_verify");
        jdbc.execute("DROP TRIGGER IF EXISTS agent_execution_delay ON "
                + "phase3a2_concurrency_verify.cattle_command_receipts");
        jdbc.execute("DROP FUNCTION IF EXISTS phase3a2_concurrency_verify.agent_execution_delay()");
        jdbc.execute("DROP SEQUENCE IF EXISTS phase3a2_concurrency_verify.agent_execution_delay_hits");
        jdbc.execute("CREATE SEQUENCE phase3a2_concurrency_verify.agent_execution_delay_hits");
        jdbc.execute("""
                CREATE FUNCTION phase3a2_concurrency_verify.agent_execution_delay()
                RETURNS trigger AS $fn$
                DECLARE deadline timestamptz;
                BEGIN
                  PERFORM nextval('phase3a2_concurrency_verify.agent_execution_delay_hits');
                  SELECT expires_at INTO deadline FROM agent_action_proposals
                  WHERE id=split_part(NEW.command_key, ':', 2)::uuid;
                  PERFORM pg_sleep(GREATEST(0,
                    EXTRACT(EPOCH FROM deadline-clock_timestamp()) + 0.1)::double precision);
                  RETURN NEW;
                END;
                $fn$ LANGUAGE plpgsql
                """);
        jdbc.execute("""
                CREATE TRIGGER agent_execution_delay
                AFTER INSERT ON phase3a2_concurrency_verify.cattle_command_receipts
                FOR EACH ROW WHEN (NEW.route='/care-schedules'
                    AND NEW.command_key LIKE 'agent-proposal:%')
                EXECUTE FUNCTION phase3a2_concurrency_verify.agent_execution_delay()
                """);
        try {
            Integer syncBefore = jdbc.queryForObject("SELECT count(*) FROM sync_change_logs WHERE farm_id=?",
                    Integer.class, actor.farmId());
            Integer auditBefore = jdbc.queryForObject("SELECT count(*) FROM operations_audit_logs WHERE farm_id=?",
                    Integer.class, actor.farmId());
            jdbc.update("UPDATE agent_action_proposals "
                    + "SET expires_at=clock_timestamp()+interval '2 seconds' WHERE id=?", proposalId);

            mvc.perform(post("/agent/action-proposals/" + proposalId + "/execute")
                            .with(request -> { request.setRemoteAddr("deadline-" + UUID.randomUUID());
                                return request; })
                            .header("Authorization", "Bearer " + actor.token())
                            .header("X-Farm-Id", actor.farmId()))
                    .andExpect(status().isConflict());

            assertThat(jdbc.queryForObject("SELECT is_called FROM "
                    + "phase3a2_concurrency_verify.agent_execution_delay_hits", Boolean.class)).isTrue();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?",
                    Integer.class, actor.farmId())).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM work_tasks WHERE farm_id=?",
                    Integer.class, actor.farmId())).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts "
                    + "WHERE farm_id=? AND command_key=?", Integer.class, actor.farmId(),
                    "agent-proposal:" + proposalId)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_change_logs WHERE farm_id=?",
                    Integer.class, actor.farmId())).isEqualTo(syncBefore);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM operations_audit_logs WHERE farm_id=?",
                    Integer.class, actor.farmId())).isEqualTo(auditBefore);
            assertThat(jdbc.queryForObject("SELECT execution_status FROM agent_action_proposals WHERE id=?",
                    String.class, proposalId)).isEqualTo("EXPIRED");
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS agent_execution_delay ON "
                    + "phase3a2_concurrency_verify.cattle_command_receipts");
            jdbc.execute("DROP FUNCTION IF EXISTS phase3a2_concurrency_verify.agent_execution_delay()");
            jdbc.execute("DROP SEQUENCE IF EXISTS phase3a2_concurrency_verify.agent_execution_delay_hits");
        }
    }

    @Test
    void deadlineAfterSuccessUpdateButBeforeCommitStillRollsBack() throws Exception {
        Actor actor = owner();
        UUID proposalId = confirmedCareProposal(actor);
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class))
                .isEqualTo("phase3a2_concurrency_verify");
        jdbc.execute("DROP TRIGGER IF EXISTS agent_commit_delay ON "
                + "phase3a2_concurrency_verify.agent_action_proposal_events");
        jdbc.execute("DROP FUNCTION IF EXISTS phase3a2_concurrency_verify.agent_commit_delay()");
        jdbc.execute("DROP SEQUENCE IF EXISTS phase3a2_concurrency_verify.agent_commit_delay_hits");
        jdbc.execute("CREATE SEQUENCE phase3a2_concurrency_verify.agent_commit_delay_hits");
        jdbc.execute("""
                CREATE FUNCTION phase3a2_concurrency_verify.agent_commit_delay()
                RETURNS trigger AS $fn$
                DECLARE deadline timestamptz;
                BEGIN
                  PERFORM nextval('phase3a2_concurrency_verify.agent_commit_delay_hits');
                  SELECT expires_at INTO deadline FROM agent_action_proposals WHERE id=NEW.proposal_id;
                  PERFORM pg_sleep(GREATEST(0,
                    EXTRACT(EPOCH FROM deadline-clock_timestamp()) + 0.1)::double precision);
                  RETURN NEW;
                END;
                $fn$ LANGUAGE plpgsql
                """);
        jdbc.execute("""
                CREATE TRIGGER agent_commit_delay
                AFTER INSERT ON phase3a2_concurrency_verify.agent_action_proposal_events
                FOR EACH ROW WHEN (NEW.event_type='EXEC_OK')
                EXECUTE FUNCTION phase3a2_concurrency_verify.agent_commit_delay()
                """);
        try {
            jdbc.update("UPDATE agent_action_proposals "
                    + "SET expires_at=clock_timestamp()+interval '2 seconds' WHERE id=?", proposalId);
            mvc.perform(post("/agent/action-proposals/" + proposalId + "/execute")
                            .with(request -> { request.setRemoteAddr("commit-delay-" + UUID.randomUUID());
                                return request; })
                            .header("Authorization", "Bearer " + actor.token())
                            .header("X-Farm-Id", actor.farmId()))
                    .andExpect(status().isConflict());
            assertThat(jdbc.queryForObject("SELECT is_called FROM "
                    + "phase3a2_concurrency_verify.agent_commit_delay_hits", Boolean.class)).isTrue();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?",
                    Integer.class, actor.farmId())).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts "
                    + "WHERE farm_id=? AND command_key=?", Integer.class, actor.farmId(),
                    "agent-proposal:" + proposalId)).isZero();
            assertThat(jdbc.queryForObject("SELECT execution_status FROM agent_action_proposals WHERE id=?",
                    String.class, proposalId)).isEqualTo("EXPIRED");
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS agent_commit_delay ON "
                    + "phase3a2_concurrency_verify.agent_action_proposal_events");
            jdbc.execute("DROP FUNCTION IF EXISTS phase3a2_concurrency_verify.agent_commit_delay()");
            jdbc.execute("DROP SEQUENCE IF EXISTS phase3a2_concurrency_verify.agent_commit_delay_hits");
        }
    }

    @Test
    void oppositeConcurrentDecisionsHaveOneWinnerAndOneAuditEvent() throws Exception {
        Actor actor = owner();
        String cattleResponse = mvc.perform(post("/cattle")
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("code", "RACE-CATTLE", "breed", "Brahman",
                                "sex", "MALE", "birthDate", "2024-01-01", "source", "Purchased",
                                "entryDate", "2026-01-01", "purchasePrice", 1000,
                                "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID cattleId = UUID.fromString(json.readTree(cattleResponse).at("/data/id").asText());
        String conversation = mvc.perform(post("/agent/conversations")
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String conversationId = json.readTree(conversation).at("/data/id").asText();
        String proposal = mvc.perform(post("/agent/conversations/" + conversationId + "/action-proposals")
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("cattleId", cattleId, "taskContent", "Kiểm tra",
                                "scheduledAt", LocalDateTime.now().plusDays(2).withNano(0).toString(), "priority", "NORMAL", "durationMinutes", 30))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID proposalId = UUID.fromString(json.readTree(proposal).at("/data/proposalId").asText());

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        int confirmStatus;
        int rejectStatus;
        try {
            Callable<Integer> confirm = () -> decision(actor, proposalId, "confirm", ready, start);
            Callable<Integer> reject = () -> decision(actor, proposalId, "reject", ready, start);
            Future<Integer> first = pool.submit(confirm);
            Future<Integer> second = pool.submit(reject);
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            confirmStatus = first.get(20, TimeUnit.SECONDS);
            rejectStatus = second.get(20, TimeUnit.SECONDS);
            assertThat(List.of(confirmStatus, rejectStatus))
                    .containsExactlyInAnyOrder(200, 409);
        } finally {
            start.countDown();
            pool.shutdownNow();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }

        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events WHERE proposal_id=?",
                Integer.class, proposalId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class,
                actor.farmId())).isZero();
        String finalResponse = mvc.perform(get("/agent/action-proposals/" + proposalId)
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(finalResponse).at("/data/confirmationStatus").asText())
                .isEqualTo(confirmStatus == 200 ? "CONFIRMED_PENDING_EXECUTION" : "REJECTED");
        assertThat(jdbc.queryForObject("SELECT event_type FROM agent_action_proposal_events "
                        + "WHERE proposal_id=? AND event_type<>'CREATE'", String.class, proposalId))
                .isEqualTo(confirmStatus == 200 ? "CONFIRM" : "REJECT");
    }

    private int decision(Actor actor, UUID proposalId, String action,
                         CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown();
        assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
        return mvc.perform(post("/agent/action-proposals/" + proposalId + "/" + action)
                        .with(request -> { request.setRemoteAddr("198.51.100." + ("confirm".equals(action) ? 1 : 2)); return request; })
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andReturn().getResponse().getStatus();
    }
}
