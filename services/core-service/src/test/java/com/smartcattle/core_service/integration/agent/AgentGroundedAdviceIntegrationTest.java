package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.GeneratedAdvice;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.GuidanceCode;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.AdviceData;
import com.smartcattle.core_service.domain.agent.planning.AgentAdviceGenerator;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.agent.planning.AgentIntentPlanner;
import com.smartcattle.core_service.domain.agent.dialogue.AgentMessagePersistence;
import com.smartcattle.core_service.domain.agent.planning.AgentAdviceLoopbackFixture;
import com.smartcattle.core_service.domain.agent.advice.AgentAdviceSourcePolicy;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.ArgumentMatchers.any;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AgentGroundedAdviceIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanupSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    static class ProviderFixture {
        final AtomicInteger plans = new AtomicInteger(), generations = new AtomicInteger();
        Runnable duringGeneration = () -> { };
        boolean fail;
        AiFailureEvidence failureEvidence = AiFailureEvidence.NO_DISPATCH;
        AgentIntentPlanner httpPlanner;
        AgentAdviceGenerator httpGenerator;
        AgentIntent plan(String prompt) {
            plans.incrementAndGet();
            if (httpPlanner != null) return httpPlanner.plan(prompt);
            String[] parts = prompt.split(" ");
            if (parts[0].equals("fcr.summary")) return new AgentIntent(ReplyKind.ADVICE, parts[0], parts[1],
                    null, "2026-09-01T00:00:00", "2026-09-02T00:00:00", null, null);
            if (parts[0].equals("finance.summary")) return new AgentIntent(ReplyKind.ADVICE, parts[0], null,
                    null, "2026-09-01", "2026-09-02", null, null);
            return new AgentIntent(ReplyKind.ADVICE, parts[0], parts.length == 2 ? parts[1] : null,
                    null, null, null, null, null);
        }
    }
    @TestConfiguration
    static class Providers {
        @Bean ProviderFixture fixture() { return new ProviderFixture(); }
        @Bean @Primary AgentIntentPlanner advicePlanner(ProviderFixture fixture) { return fixture::plan; }
        @Bean @Primary AgentAdviceGenerator adviceGenerator(ProviderFixture fixture) {
            return request -> {
                fixture.generations.incrementAndGet();
                if (fixture.httpGenerator != null) return fixture.httpGenerator.generate(request);
                fixture.duringGeneration.run();
                if (fixture.fail) throw new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE, fixture.failureEvidence);
                return request.grounding().facts().isEmpty()
                        ? new GeneratedAdvice(List.of("Hãy ghi nhận quan sát thực tế."), List.of(), List.of())
                        : new GeneratedAdvice(List.of("Dữ liệu ghi nhận: {{F1}}."), List.of("F1"), List.of());
            };
        }
    }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired ProviderFixture provider;
    @Autowired PlatformTransactionManager transactions;
    @MockitoSpyBean AgentMessagePersistence persistence;
    @MockitoSpyBean AgentAdviceSourcePolicy sourcePolicy;
    @BeforeEach void resetProvider() { provider.plans.set(0); provider.generations.set(0); provider.fail = false;
        provider.failureEvidence = AiFailureEvidence.NO_DISPATCH; provider.duringGeneration = () -> { };
        provider.httpPlanner = null; provider.httpGenerator = null; }

    record Actor(UUID user, UUID farm, String bearer) { }
    private Actor owner() throws Exception {
        String name = "advice_" + UUID.randomUUID().toString().replace("-", "");
        JsonNode data = json.readTree(mvc.perform(post("/test/farms").with(r -> { r.setRemoteAddr(name); return r; })
                .contentType("application/json").content(json.writeValueAsString(Map.of("username", name,
                        "email", name + "@example.test", "password", "StrongPass!123", "farmName", name))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        return new Actor(UUID.fromString(data.at("/user/id").asText()), UUID.fromString(data.at("/user/memberships/0/farmId").asText()),
                "Bearer " + data.path("token").asText());
    }
    private UUID conversation(Actor actor) throws Exception {
        return UUID.fromString(json.readTree(mvc.perform(post("/agent/conversations").header("Authorization", actor.bearer())
                .with(r -> { r.setRemoteAddr(actor.user().toString()); return r; })
                .header("X-Farm-Id", actor.farm())).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).at("/data/id").asText());
    }
    private UUID barn(Actor actor) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,30,'ACTIVE')", id, actor.farm(), "Private barn");
        return id;
    }
    private JsonNode ask(Actor actor, UUID conversation, String prompt, String key, int expected) throws Exception {
        return ask(actor, conversation, prompt, key, expected, "vi");
    }
    private JsonNode ask(Actor actor, UUID conversation, String prompt, String key, int expected, String locale) throws Exception {
        return json.readTree(mvc.perform(post("/agent/conversations/" + conversation + "/messages")
                .with(r -> { r.setRemoteAddr(actor.user().toString()); return r; })
                .header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm()).header("Idempotency-Key", key).header("Accept-Language", locale)
                .contentType("application/json").content(json.writeValueAsString(Map.of("content", prompt))))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString()).path("data");
    }

    private UUID fcrBatch(Actor actor) {
        UUID batch = UUID.randomUUID();
        jdbc.update("insert into production_batches(id,farm_id,name,start_date,status) values (?,?,?,'2026-01-01','ACTIVE')",
                batch, actor.farm(), "Advice FCR fixture");
        return batch;
    }

    @Test void workerFcrReadAndAdviceShareOperationalPolicy() throws Exception {
        Actor owner = owner(), identity = owner();
        UUID member = UUID.randomUUID(), batch = fcrBatch(owner);
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",
                member, owner.farm(), identity.user());
        Actor worker = new Actor(identity.user(), owner.farm(), identity.bearer());
        UUID conversation = conversation(worker);
        String prompt = "fcr.summary " + batch, key = AgentRetryTestFixtures.key();
        var advice = ask(worker, conversation, prompt, key, 201);
        assertThat(advice.path("kind").asText()).isEqualTo("ADVICE");
        assertThat(advice.at("/data/contextTool").asText()).isEqualTo("fcr.summary");
        assertThat(advice.path("sources").toString()).contains(batch.toString());
        assertThat(ask(worker, conversation, prompt, key, 201)).isEqualTo(advice);
        assertThat(provider.generations).hasValue(1);
        provider.httpPlanner = ignored -> new AgentIntent(ReplyKind.READ, "fcr.summary", batch.toString(),
                null, "2026-09-01T00:00:00", "2026-09-02T00:00:00", null, null);
        var read = ask(worker, conversation, prompt, AgentRetryTestFixtures.key(), 201);
        assertThat(read.path("kind").asText()).isEqualTo("READ");
        assertThat(read.at("/data/fcr").isNull()).isTrue();
        assertThat(provider.generations).hasValue(1);
    }

    @Test void downgradeKeepsFcrAdviceButNotFinanceAdvice() throws Exception {
        Actor actor = owner();
        UUID batch = fcrBatch(actor), fcrConversation = conversation(actor), financeConversation = conversation(actor);
        String fcrPrompt = "fcr.summary " + batch, fcrKey = AgentRetryTestFixtures.key(), financeKey = AgentRetryTestFixtures.key();
        var before = ask(actor, fcrConversation, fcrPrompt, fcrKey, 201);
        ask(actor, financeConversation, "finance.summary", financeKey, 201);
        jdbc.update("update farm_memberships set farm_role='FIELD_WORKER' where farm_id=? and user_id=?", actor.farm(), actor.user());
        assertThat(ask(actor, fcrConversation, fcrPrompt, fcrKey, 201)).isEqualTo(before);
        mvc.perform(get("/agent/conversations/" + fcrConversation).header("Authorization", actor.bearer())
                .header("X-Farm-Id", actor.farm())).andExpect(status().isOk());
        ask(actor, financeConversation, "finance.summary", financeKey, 403);
        mvc.perform(get("/agent/conversations/" + financeConversation).header("Authorization", actor.bearer())
                .header("X-Farm-Id", actor.farm())).andExpect(status().isForbidden());
        assertThat(provider.generations).hasValue(2);
    }

    @Test void revocationDuringFcrGenerationPreventsSaveReplayAndHistory() throws Exception {
        Actor actor = owner(); UUID batch = fcrBatch(actor), conversation = conversation(actor);
        String key = AgentRetryTestFixtures.key();
        provider.duringGeneration = () -> jdbc.update("update farm_memberships set status='DISABLED' where farm_id=? and user_id=?",
                actor.farm(), actor.user());
        ask(actor, conversation, "fcr.summary " + batch, key, 403);
        assertThat(jdbc.queryForObject("select count(*) from agent_messages where conversation_id=?", Integer.class, conversation)).isZero();
        ask(actor, conversation, "fcr.summary " + batch, key, 403);
        mvc.perform(get("/agent/conversations/" + conversation).header("Authorization", actor.bearer())
                .header("X-Farm-Id", actor.farm())).andExpect(status().isForbidden());
        assertThat(provider.generations).hasValue(1);
    }

    @Test void readReplayAndHistoryRejectOwnerOnlySnapshotAfterDemotion() throws Exception {
        Actor actor = owner(); UUID conversation = conversation(actor);
        provider.httpPlanner = ignored -> new AgentIntent(ReplyKind.READ, "finance.summary", null,
                null, "2026-09-01", "2026-09-02", null, null);
        String key = AgentRetryTestFixtures.key();
        assertThat(ask(actor, conversation, "finance.summary", key, 201).path("kind").asText()).isEqualTo("READ");
        jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=? AND user_id=?",
                actor.farm(), actor.user());
        ask(actor, conversation, "finance.summary", key, 403);
        mvc.perform(get("/agent/conversations/" + conversation).header("Authorization", actor.bearer())
                .header("X-Farm-Id", actor.farm())).andExpect(status().isForbidden());
        assertThat(provider.plans).hasValue(1); assertThat(provider.generations).hasValue(0);
        assertThat(jdbc.queryForObject("SELECT sum(used) FROM farm_ai_usage_buckets WHERE farm_id=?",
                Long.class, actor.farm())).isEqualTo(1);
    }

    @Test void readReplayAndHistoryRejectSourceRemovedAfterSave() throws Exception {
        Actor actor = owner(); UUID conversation = conversation(actor), barn = barn(actor);
        provider.httpPlanner = ignored -> new AgentIntent("barn.get", barn.toString(), null);
        String key = AgentRetryTestFixtures.key(), prompt = "barn.get " + barn;
        ask(actor, conversation, prompt, key, 201);
        jdbc.update("DELETE FROM barns WHERE id=? AND farm_id=?", barn, actor.farm());
        ask(actor, conversation, prompt, key, 403);
        mvc.perform(get("/agent/conversations/" + conversation).header("Authorization", actor.bearer())
                .header("X-Farm-Id", actor.farm())).andExpect(status().isForbidden());
        assertThat(provider.plans).hasValue(1); assertThat(provider.generations).hasValue(0);
    }

    @Test void readReassignmentRejectsSavedWorkerSnapshot() throws Exception {
        Actor owner = owner(), identity = owner(); UUID member = UUID.randomUUID(), schedule = UUID.randomUUID();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                member, owner.farm(), identity.user());
        jdbc.update("INSERT INTO care_schedules(id,farm_id,barn_id,task_content,scheduled_at,priority,assigned_membership_id,status,created_by) "
                + "VALUES (?,?,?,'Assigned care','2026-01-01 08:00','NORMAL',?,'PLANNED',?)",
                schedule, owner.farm(), barn(owner), member, owner.user());
        Actor worker = new Actor(identity.user(), owner.farm(), identity.bearer()); UUID conversation = conversation(worker);
        provider.httpPlanner = ignored -> new AgentIntent("care.schedule.get", schedule.toString(), null);
        String prompt = "care.schedule.get " + schedule, key = AgentRetryTestFixtures.key();
        ask(worker, conversation, prompt, key, 201);
        jdbc.update("UPDATE care_schedules SET assigned_membership_id=null WHERE id=?", schedule);
        ask(worker, conversation, prompt, key, 403);
        mvc.perform(get("/agent/conversations/" + conversation).header("Authorization", worker.bearer())
                .header("X-Farm-Id", worker.farm())).andExpect(status().isForbidden());
        assertThat(provider.plans).hasValue(1); assertThat(provider.generations).hasValue(0);
    }

    @Test void readFinalizationRechecksPermissionAfterToolRead() throws Exception {
        Actor actor = owner(); UUID conversation = conversation(actor);
        provider.httpPlanner = ignored -> new AgentIntent(ReplyKind.READ, "finance.summary", null,
                null, "2026-09-01", "2026-09-02", null, null);
        doAnswer(invocation -> {
            jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=? AND user_id=?",
                    actor.farm(), actor.user());
            return invocation.callRealMethod();
        }).when(persistence).complete(any(), any(), any(), any(), any());
        ask(actor, conversation, "finance.summary", AgentRetryTestFixtures.key(), 403);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?",
                Integer.class, conversation)).isZero();
        assertThat(provider.plans).hasValue(1); assertThat(provider.generations).hasValue(0);
    }

    @Test void generatedAndFallbackReplayPreserveOneUsageUnit() throws Exception {
        Actor actor = owner(); UUID conversation = conversation(actor); UUID barn = barn(actor);
        for (boolean fallback : List.of(false, true)) {
            provider.fail = fallback;
            String key = AgentRetryTestFixtures.key(), prompt = "barn.get " + barn;
            JsonNode result = ask(actor, conversation, prompt, key, 201);
            assertThat(result.at("/data/generation").asText()).isEqualTo(fallback ? "FALLBACK" : "GENERATED");
            assertThat(result.at("/data/contextTool").asText()).isEqualTo("barn.get");
            assertThat(result.path("sources").size()).isEqualTo(1);
            assertThat(result.path("content").asText()).contains("tham khảo", "bác sĩ thú y");
            assertThat(ask(actor, conversation, prompt, key, 201)).isEqualTo(result);
        }
        assertThat(provider.plans).hasValue(2); assertThat(provider.generations).hasValue(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_ai_operations WHERE farm_id=? AND state='SUCCEEDED'", Integer.class, actor.farm())).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT sum(used) FROM farm_ai_usage_buckets WHERE farm_id=?", Long.class, actor.farm())).isEqualTo(2);
    }

    @Test void protectedReplayAndHistoryRecheckCurrentSourceRights() throws Exception {
        Actor actor = owner(); UUID conversation = conversation(actor); UUID barn = barn(actor);
        String key = AgentRetryTestFixtures.key(), prompt = "barn.get " + barn;
        ask(actor, conversation, prompt, key, 201);
        // A protected source is no longer present, even though the conversation remains owned.
        jdbc.update("DELETE FROM barns WHERE id=? AND farm_id=?", barn, actor.farm());
        ask(actor, conversation, prompt, key, 403);
        mvc.perform(get("/agent/conversations/" + conversation).header("Authorization", actor.bearer())
                .header("X-Farm-Id", actor.farm())).andExpect(status().isForbidden());
        assertThat(provider.plans).hasValue(1); assertThat(provider.generations).hasValue(1);
    }

    @Test void sourceRevokedBeforeSaveRollsBackExchange() throws Exception {
        Actor actor = owner(); UUID conversation = conversation(actor); UUID barn = barn(actor);
        provider.duringGeneration = () -> jdbc.update("DELETE FROM barns WHERE id=? AND farm_id=?", barn, actor.farm());
        ask(actor, conversation, "barn.get " + barn, AgentRetryTestFixtures.key(), 403);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?", Integer.class, conversation)).isZero();
        assertThat(provider.generations).hasValue(1);
    }

    @Test void explicitGeneralFollowUpUsesLastAnswerWithoutPlanningAgainOrReplayingTwice() throws Exception {
        Actor actor = owner();
        UUID conversation = conversation(actor);
        provider.httpGenerator = request -> new GeneratedAdvice(List.of("Lót nền.", "Giữ khô."), List.of(),
                List.of(GuidanceCode.RECORD_OBSERVATIONS, GuidanceCode.CONSULT_VETERINARIAN));
        var first = ask(actor, conversation, "none", AgentRetryTestFixtures.key(), 201, "vi");
        assertThat(first.path("content").asText()).contains("Ghi nhận quan sát", "Tham khảo bác sĩ");
        provider.httpGenerator = request -> {
            assertThat(request.prompt()).contains("Lót nền.", "Giữ khô.")
                    .doesNotContain("Không thay thế chẩn đoán", "Ghi nhận quan sát", "Tham khảo bác sĩ");
            return new GeneratedAdvice(List.of("Check the trough."), List.of(), List.of());
        };
        String key = AgentRetryTestFixtures.key();
        String prompt = "Can you elaborate on the second step?";
        JsonNode result = ask(actor, conversation, prompt, key, 201, "en");
        assertThat(result.path("content").asText()).startsWith("Check the trough.");
        assertThat(ask(actor, conversation, prompt, key, 201, "en")).isEqualTo(result);
        assertThat(provider.plans).hasValue(1);
        assertThat(provider.generations).hasValue(2);
        assertThat(jdbc.queryForObject("SELECT sum(used) FROM farm_ai_usage_buckets WHERE farm_id=?",
                Long.class, actor.farm())).isEqualTo(2);
    }

    @Test void unavailableSoleAdviceCallDoesNotTurnNoDispatchIntoAChargedFallback() throws Exception {
        Actor actor = owner();
        UUID conversation = conversation(actor);
        ask(actor, conversation, "none", AgentRetryTestFixtures.key(), 201);
        provider.fail = true;
        ask(actor, conversation, "Giải thích thêm ý thứ hai", AgentRetryTestFixtures.key(), 503);
        assertThat(provider.plans).hasValue(1);
        assertThat(provider.generations).hasValue(2);
        assertThat(jdbc.queryForObject("SELECT sum(used) FROM farm_ai_usage_buckets WHERE farm_id=?",
                Long.class, actor.farm())).isEqualTo(1);
    }

    @Test void generalAdviceHasNoInventedSourcesAndLegacyNullDataStillReads() throws Exception {
        Actor actor = owner(); UUID conversation = conversation(actor);
        jdbc.update("INSERT INTO agent_messages(id,conversation_id,farm_id,role,content,reply_kind) VALUES (?,?,?,'ASSISTANT','Legacy advice','ADVICE')",
                UUID.randomUUID(), conversation, actor.farm());
        JsonNode reply = ask(actor, conversation, "none", AgentRetryTestFixtures.key(), 201);
        assertThat(reply.at("/data/contextStatus").asText()).isEqualTo("GENERAL");
        assertThat(reply.path("sources")).isEmpty();
        mvc.perform(get("/agent/conversations/" + conversation).header("Authorization", actor.bearer())
                .header("X-Farm-Id", actor.farm())).andExpect(status().isOk());
    }

    @Test void roleOrAssignmentRevokedDuringGenerationNeverLeaks() throws Exception {
        Actor owner = owner(); UUID barn = barn(owner);
        for (boolean ownerOnly : List.of(false, true)) {
            Actor identity = ownerOnly ? owner : owner();
            UUID member = ownerOnly ? jdbc.queryForObject("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?", UUID.class, owner.farm(), owner.user()) : UUID.randomUUID();
            UUID schedule = UUID.randomUUID();
            if (!ownerOnly) jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                    member, owner.farm(), identity.user());
            Actor worker = new Actor(identity.user(), owner.farm(), identity.bearer());
            jdbc.update("INSERT INTO care_schedules(id,farm_id,barn_id,task_content,scheduled_at,priority,assigned_membership_id,status,created_by) "
                    + "VALUES (?,?,?,'Private work','2026-01-01 08:00','NORMAL',?,'PLANNED',?)", schedule, owner.farm(), barn, member, owner.user());
            UUID conversation = conversation(worker);
            provider.duringGeneration = ownerOnly
                    ? () -> jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE id=?", member)
                    : () -> jdbc.update("UPDATE care_schedules SET assigned_membership_id=null WHERE id=?", schedule);
            ask(worker, conversation, ownerOnly ? "sale.plan.list" : "care.schedule.get " + schedule, AgentRetryTestFixtures.key(), 403);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?", Integer.class, conversation)).isZero();
        }
        assertThat(provider.generations).hasValue(2);
    }

    @Test void retainedListSourceMovedToSecondPageStillAuthorizes() throws Exception {
        Actor actor = owner(); UUID conversation = conversation(actor); UUID original = barn(actor);
        provider.duringGeneration = () -> {
            for (int i = 0; i < 15; i++) {
                UUID id = UUID.randomUUID();
                jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status,created_at) VALUES (?,?,?,20,'ACTIVE','2020-01-01')",
                        id, actor.farm(), "Earlier barn " + i);
            }
        };
        String key = AgentRetryTestFixtures.key();
        JsonNode saved = ask(actor, conversation, "barn.list", key, 201);
        assertThat(saved.at("/sources/0/resourceId").asText()).isEqualTo(original.toString());
        jdbc.update("UPDATE barns SET capacity=99 WHERE id=?", original);
        assertThat(ask(actor, conversation, "barn.list", key, 201)).isEqualTo(saved);
        assertThat(provider.plans).hasValue(1); assertThat(provider.generations).hasValue(1);
    }

    @Test void stalledGeneratorDoesNotHoldDatabaseConnection() throws Exception {
        Actor actor = owner(); UUID conversation = conversation(actor); UUID barn = barn(actor);
        provider.duringGeneration = () -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            try (var executor = Executors.newSingleThreadExecutor()) {
                var writer = executor.submit(() -> new TransactionTemplate(transactions).execute(status -> {
                    jdbc.execute("SET LOCAL lock_timeout='2s'");
                    return jdbc.update("UPDATE farms SET name=name WHERE id=?", actor.farm());
                }));
                assertThat(writer.get(3, TimeUnit.SECONDS)).isEqualTo(1);
            } catch (Exception failure) { throw new AssertionError("SQL writer blocked during provider work", failure); }
        };
        ask(actor, conversation, "barn.get " + barn, AgentRetryTestFixtures.key(), 201);
    }

    @Test void generatorNoDispatchCannotErasePlannerDispatchEvidence() throws Exception {
        Actor actor = owner(); UUID conversation = conversation(actor); UUID barn = barn(actor);
        provider.fail = true;
        // Isolated fixture trigger rejects finalization; it does not corrupt/reset application data.
        jdbc.execute("CREATE FUNCTION advice_test_reject() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'fixture rejection'; END $$");
        jdbc.execute("CREATE TRIGGER advice_test_reject BEFORE INSERT ON agent_messages FOR EACH ROW EXECUTE FUNCTION advice_test_reject()");
        String key = AgentRetryTestFixtures.key(), prompt = "barn.get " + barn;
        try {
            ask(actor, conversation, prompt, key, 503);
        } finally {
            jdbc.execute("DROP TRIGGER advice_test_reject ON agent_messages"); jdbc.execute("DROP FUNCTION advice_test_reject()");
        }
        assertThat(jdbc.queryForObject("SELECT state FROM farm_ai_operations WHERE farm_id=? AND request_key=?", String.class, actor.farm(), key)).isEqualTo("UNCERTAIN");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?", Integer.class, conversation)).isZero();
        ask(actor, conversation, prompt, key, 409);
        assertThat(provider.plans).hasValue(1); assertThat(provider.generations).hasValue(1);
    }

    @Test void unknownGeneratorDispatchAndDatabaseAckLossNeverRedispatch() throws Exception {
        Actor actor = owner(); UUID conversation = conversation(actor); UUID barn = barn(actor);
        provider.fail = true; provider.failureEvidence = AiFailureEvidence.UNKNOWN;
        AtomicBoolean afterCommit = new AtomicBoolean();
        doAnswer(invocation -> {
            Object result = invocation.callRealMethod();
            if (afterCommit.compareAndSet(false, true)) throw new TransactionSystemException("Synthetic lost acknowledgement");
            return result;
        }).when(persistence).complete(any(), any(), any(), any(), any());
        String key = AgentRetryTestFixtures.key(), prompt = "barn.get " + barn;
        ask(actor, conversation, prompt, key, 500);
        JsonNode replay = ask(actor, conversation, prompt, key, 201);
        assertThat(replay.at("/data/generation").asText()).isEqualTo("FALLBACK");
        assertThat(jdbc.queryForObject("SELECT sum(used) FROM farm_ai_usage_buckets WHERE farm_id=?", Long.class, actor.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?", Integer.class, conversation)).isEqualTo(2);
        assertThat(provider.plans).hasValue(1); assertThat(provider.generations).hasValue(1);
    }

    @Test void actualLoopbackPlannerAndGeneratorDispatchTwiceAndReplayZero() throws Exception {
        Actor actor = owner(); UUID conversation = conversation(actor);
        try (var local = new AgentAdviceLoopbackFixture()) {
            provider.httpPlanner = local.planner(); provider.httpGenerator = local.generator();
            for (boolean fallback : List.of(false, true)) {
                local.rejectGeneration = fallback;
                String key = AgentRetryTestFixtures.key();
                JsonNode saved = ask(actor, conversation, "none", key, 201);
                assertThat(saved.at("/data/generation").asText()).isEqualTo(fallback ? "FALLBACK" : "GENERATED");
                assertThat(ask(actor, conversation, "none", key, 201)).isEqualTo(saved);
            }
            assertThat(local.plannerCalls).hasValue(2); assertThat(local.generatorCalls).hasValue(2);
            assertThat(jdbc.queryForObject("SELECT sum(used) FROM farm_ai_usage_buckets WHERE farm_id=?", Long.class, actor.farm())).isEqualTo(2);
        } finally { provider.httpPlanner = null; provider.httpGenerator = null; }
    }

    @Test void noDataInEnglishAndForeignSourceNeverBecomesFallback() throws Exception {
        Actor actor = owner(); UUID conversation = conversation(actor);
        JsonNode empty = ask(actor, conversation, "barn.list", AgentRetryTestFixtures.key(), 201, "en");
        assertThat(empty.at("/data/contextStatus").asText()).isEqualTo("NO_DATA");
        assertThat(empty.at("/data/locale").asText()).isEqualTo("en");
        assertThat(empty.at("/data/groundedAt").asText()).isNotBlank();
        assertThat(empty.path("content").asText()).contains("For reference only", "not a diagnosis");
        Actor other = owner(); UUID foreign = barn(other);
        int before = provider.generations.get();
        String key = AgentRetryTestFixtures.key(), prompt = "barn.get " + foreign;
        ask(actor, conversation, prompt, key, 404);
        ask(actor, conversation, prompt, key, 404);
        assertThat(provider.generations).hasValue(before);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?", Integer.class, conversation)).isEqualTo(2);
    }

    @Test void concurrentSameKeyHasOneWinnerAndChangedPayloadConflicts() throws Exception {
        Actor actor = owner(); UUID conversation = conversation(actor); UUID barn = barn(actor);
        String key = AgentRetryTestFixtures.key(), prompt = "barn.get " + barn;
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        provider.duringGeneration = () -> {
            entered.countDown();
            try { if (!release.await(8, TimeUnit.SECONDS)) throw new IllegalStateException("Fixture barrier expired"); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException("Fixture interrupted"); }
        };
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var winner = executor.submit(() -> ask(actor, conversation, prompt, key, 201));
            try {
                assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                ask(actor, conversation, prompt, key, 409);
                ask(actor, conversation, "none", key, 409);
            } finally { release.countDown(); }
            JsonNode saved = winner.get(10, TimeUnit.SECONDS);
            assertThat(ask(actor, conversation, prompt, key, 201)).isEqualTo(saved);
        }
        assertThat(provider.plans).hasValue(1); assertThat(provider.generations).hasValue(1);
        assertThat(jdbc.queryForObject("SELECT sum(used) FROM farm_ai_usage_buckets WHERE farm_id=?", Long.class, actor.farm())).isEqualTo(1);
    }

    @Test void sourceWriterWaitsForAtomicCompletionGrant() throws Exception {
        Actor actor = owner(); UUID conversation = conversation(actor); UUID barn = barn(actor);
        CountDownLatch atGrant = new CountDownLatch(1), release = new CountDownLatch(1), writerStarted = new CountDownLatch(1);
        // Intercept the final SQL authorization, after its locks are acquired but before exchange INSERT.
        AgentAdviceSourcePolicy target = AopTestUtils.getUltimateTargetObject(sourcePolicy);
        doAnswer(invocation -> {
            Object result = invocation.callRealMethod(); atGrant.countDown();
            if (!release.await(8, TimeUnit.SECONDS)) throw new IllegalStateException("Fixture barrier expired");
            return result;
        }).when(target).requireVisibleInTransaction(any(), any(), any(), any());
        String key = AgentRetryTestFixtures.key(), prompt = "barn.get " + barn;
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var answer = executor.submit(() -> ask(actor, conversation, prompt, key, 201));
            try {
                assertThat(atGrant.await(5, TimeUnit.SECONDS)).isTrue();
                var writer = executor.submit(() -> new TransactionTemplate(transactions).execute(status -> {
                    jdbc.execute("SET LOCAL lock_timeout='4s'"); writerStarted.countDown();
                    jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, actor.farm());
                    return jdbc.update("DELETE FROM barns WHERE id=? AND farm_id=?", barn, actor.farm());
                }));
                assertThat(writerStarted.await(2, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> writer.get(200, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                release.countDown(); answer.get(10, TimeUnit.SECONDS);
                assertThat(writer.get(5, TimeUnit.SECONDS)).isEqualTo(1);
            } finally { release.countDown(); }
        }
        ask(actor, conversation, prompt, key, 403);
    }

    @Test void actualCareRecordIsVisibleWithoutCurrentAssignment() throws Exception {
        Actor owner = owner(); UUID barn = barn(owner); Actor identity = owner(); UUID membership = UUID.randomUUID(), record = UUID.randomUUID();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')", membership, owner.farm(), identity.user());
        jdbc.update("INSERT INTO care_records(id,farm_id,barn_id,performed_at,content,result,created_by) VALUES (?,?,?,'2026-01-01','Private content','Private result',?)",
                record, owner.farm(), barn, owner.user());
        Actor worker = new Actor(identity.user(), owner.farm(), identity.bearer());
        JsonNode result = ask(worker, conversation(worker), "care.record.get " + record, AgentRetryTestFixtures.key(), 201);
        assertThat(result.path("sources").size()).isEqualTo(1);
        assertThat(result.path("data").toString()).doesNotContain("Private content", "Private result");
    }

    @Test void historyKeepsEarlierSourceLocksUntilEverySnapshotIsAuthorized() throws Exception {
        Actor actor = owner(); UUID conversation = conversation(actor), first = barn(actor), second = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,30,'ACTIVE')", second, actor.farm(), "Second barn");
        ask(actor, conversation, "barn.get " + first, AgentRetryTestFixtures.key(), 201);
        ask(actor, conversation, "barn.get " + second, AgentRetryTestFixtures.key(), 201);
        CountDownLatch betweenSnapshots = new CountDownLatch(1), writerStarted = new CountDownLatch(1);
        AtomicBoolean intercepted = new AtomicBoolean(), writerBlocked = new AtomicBoolean();
        AgentAdviceSourcePolicy target = AopTestUtils.getUltimateTargetObject(sourcePolicy);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var writer = executor.submit(() -> {
                if (!betweenSnapshots.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("History barrier expired");
                return new TransactionTemplate(transactions).execute(status -> {
                    jdbc.execute("SET LOCAL lock_timeout='4s'"); writerStarted.countDown();
                    jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, actor.farm());
                    return jdbc.update("DELETE FROM barns WHERE id=? AND farm_id=?", first, actor.farm());
                });
            });
            doAnswer(invocation -> {
                var data = (AdviceData) invocation.callRealMethod();
                if (data.facts().stream().anyMatch(f -> f.source() != null && second.equals(f.source().resourceId()))
                        && intercepted.compareAndSet(false, true)) {
                    betweenSnapshots.countDown();
                    if (!writerStarted.await(2, TimeUnit.SECONDS)) throw new IllegalStateException("Writer not started");
                    try { writer.get(200, TimeUnit.MILLISECONDS); }
                    catch (TimeoutException expected) { writerBlocked.set(true); }
                }
                return data;
            }).when(target).decode(any());
            try {
                mvc.perform(get("/agent/conversations/" + conversation).header("Authorization", actor.bearer())
                        .header("X-Farm-Id", actor.farm())).andExpect(status().isOk());
            } finally { betweenSnapshots.countDown(); }
            assertThat(writer.get(5, TimeUnit.SECONDS)).isEqualTo(1);
        }
        assertThat(intercepted).isTrue();
        assertThat(writerBlocked).as("Earlier snapshot must remain authorized through the whole history grant").isTrue();
        mvc.perform(get("/agent/conversations/" + conversation).header("Authorization", actor.bearer())
                .header("X-Farm-Id", actor.farm())).andExpect(status().isForbidden());
        assertThat(provider.plans).hasValue(2); assertThat(provider.generations).hasValue(2);
    }
}
