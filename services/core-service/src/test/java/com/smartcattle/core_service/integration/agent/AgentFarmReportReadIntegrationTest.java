package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.agent.planning.AgentIntentPlanner;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.junit.jupiter.api.AfterAll;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.flyway.default-schema=phase3a1_verify",
        "spring.jpa.properties.hibernate.default_schema=phase3a1_verify",
        "spring.datasource.hikari.schema=phase3a1_verify"})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AgentFarmReportReadIntegrationTest {
    private static final String LOT_COUNT =
            "Lô Brahman · 09/12 đang nuôi bao nhiêu con? Chỉ trả lời cho lô đó, đừng cộng cả trại.";
    private static final String WRONG_DIMENSION = "Lô Vỗ béo có mấy con bò?";
    private static final String BARN_FOLLOW_UP = "Còn chuồng Vỗ béo B2 thì sao?";
    private static final String UNKNOWN_LOT = "How many cattle are in lot Z99?";
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanupSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @TestConfiguration
    static class PlannerFixture {
        @Bean @Primary AgentIntentPlanner reportPlanner() {
            return prompt -> {
                if (prompt.startsWith("fcr summary ")) return new AgentIntent(ReplyKind.READ,
                        "fcr.summary", prompt.substring(12), null,
                        "2026-01-01T00:00:00", "2026-01-02T00:00:00", null, null);
                if (prompt.startsWith("health get ")) return new AgentIntent(ReplyKind.READ,
                        "health.record.get", prompt.substring(11), null, null, null, null, null);
                if (prompt.startsWith("sale plan get ")) return new AgentIntent(ReplyKind.READ,
                        "sale.plan.get", prompt.substring(14), null, null, null, null, null);
                if (prompt.startsWith("diagnosis history ")) return new AgentIntent(ReplyKind.READ,
                        "diagnosis.history", prompt.substring(18), null, null, null, null, null);
                return switch (prompt) {
                case "finance summary" -> new AgentIntent(ReplyKind.READ, "finance.summary", null,
                        null, "2026-01-01", "2026-02-01", null, null);
                case "finance without dates" -> new AgentIntent(ReplyKind.READ, "finance.summary", null,
                        null, null, null, null, null);
                case "herd report", LOT_COUNT, WRONG_DIMENSION, BARN_FOLLOW_UP, UNKNOWN_LOT ->
                        new AgentIntent(ReplyKind.READ, "herd.report", null,
                        null, null, null, null, null);
                case "health report" -> new AgentIntent(ReplyKind.READ, "health.report", null,
                        null, "2026-01-01", "2026-02-01", null, null);
                case "health report too wide" -> new AgentIntent(ReplyKind.READ, "health.report", null,
                        null, "2025-01-01", "2026-09-01", null, null);
                case "feeding report" -> new AgentIntent(ReplyKind.READ, "feeding.report", null,
                        null, "2026-01-01", "2026-02-01", null, null);
                case "feeding report too wide" -> new AgentIntent(ReplyKind.READ, "feeding.report", null,
                        null, "2025-01-01", "2026-09-01", null, null);
                case "expenses" -> new AgentIntent(ReplyKind.READ, "expense.list", null,
                        null, null, null, null, null);
                case "sale plans" -> new AgentIntent(ReplyKind.READ, "sale.plan.list", null,
                        null, null, null, null, null);
                case "health records" -> new AgentIntent(ReplyKind.READ, "health.record.list", null,
                        null, null, null, null, null);
                case "growth report" -> new AgentIntent(ReplyKind.READ, "growth.report", null,
                        null, "2026-01-01", "2026-02-01", null, null);
                case "growth too wide" -> new AgentIntent(ReplyKind.READ, "growth.report", null,
                        null, "2025-01-01", "2026-09-01", null, null);
                case "fcr summary" -> new AgentIntent(ReplyKind.READ, "fcr.summary", null,
                        null, "2026-01-01T00:00:00", "2026-01-02T00:00:00", null, null);
                case "sale transactions" -> new AgentIntent(ReplyKind.READ, "sale.transaction.list", null,
                        null, null, null, null, null);
                default -> new AgentIntent("none", null, null);
            };
            };
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired EntityManager entityManager;

    record Actor(UUID user, UUID farm, String bearer) { }

    private Actor owner() throws Exception {
        String name = "report_" + UUID.randomUUID().toString().replace("-", "");
        JsonNode data = json.readTree(mvc.perform(post("/test/farms")
                        .with(request -> { request.setRemoteAddr(name); return request; })
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("username", name,
                                "email", name + "@example.test", "password", "StrongPass!123",
                                "farmName", name))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        return new Actor(UUID.fromString(data.at("/user/id").asText()),
                UUID.fromString(data.at("/user/memberships/0/farmId").asText()),
                "Bearer " + data.path("token").asText());
    }

    private Actor worker(Actor owner) throws Exception {
        Actor identity = owner();
        jdbc.update("""
                INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status)
                VALUES (?,?,?,'FIELD_WORKER','ACTIVE')
                """, UUID.randomUUID(), owner.farm(), identity.user());
        entityManager.clear();
        return new Actor(identity.user(), owner.farm(), identity.bearer());
    }

    private UUID conversation(Actor actor) throws Exception {
        String body = mvc.perform(post("/agent/conversations")
                        .with(request -> { request.setRemoteAddr(actor.user().toString()); return request; })
                        .header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(body).at("/data/id").asText());
    }

    private JsonNode ask(Actor actor, UUID conversation, String content, int expected) throws Exception {
        String body = mvc.perform(post("/agent/conversations/" + conversation + "/messages")
                        .header("Idempotency-Key", AgentRetryTestFixtures.key())
                        .with(request -> { request.setRemoteAddr(actor.user().toString()); return request; })
                        .header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("content", content))))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return json.readTree(body);
    }

    @Test
    void workerCannotReadOwnerFinancialSummaryEvenViaAgent() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        UUID conversation = conversation(worker);
        ask(worker, conversation, "finance summary", 403);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?",
                Integer.class, conversation)).isZero();
    }

    @Test
    void ownerSummaryRequiresBoundedDatesAndReturnsNoRawFinanceRows() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        JsonNode response = ask(owner, conversation, "finance summary", 201).at("/data");
        assertThat(response.at("/data/from").asText()).isEqualTo("2026-01-01");
        assertThat(response.at("/data/to").asText()).isEqualTo("2026-02-01");
        assertThat(response.at("/data").has("farmId")).isFalse();
        ask(owner, conversation, "finance without dates", 400);
    }

    @Test
    void workerCannotReadExpensesEvenWhenAssignedToWorkTask() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        UUID membership = jdbc.queryForObject("""
                SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?
                """, UUID.class, owner.farm(), worker.user());
        UUID barn = UUID.randomUUID();
        UUID schedule = UUID.randomUUID();
        UUID task = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,10,'ACTIVE')",
                barn, owner.farm(), "Expense barn " + barn);
        jdbc.update("""
                INSERT INTO care_schedules(id,farm_id,barn_id,task_content,scheduled_at,priority,
                                           assigned_membership_id,status,created_by)
                VALUES (?,?,?,'Check','2026-01-01 08:00','NORMAL',?,'PLANNED',?)
                """, schedule, owner.farm(), barn, membership, owner.user());
        jdbc.update("""
                INSERT INTO work_tasks(id,farm_id,care_schedule_id,scheduled_at,assigned_membership_id,status,created_by)
                VALUES (?,?,?,'2026-01-01 08:00',?,'PLANNED',?)
                """, task, owner.farm(), schedule, membership, owner.user());
        UUID assigned = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO expense_records(id,farm_id,barn_id,category,amount,incurred_date,description,
                                            work_task_id,created_by,status)
                VALUES (?,?,?,'CARE',25,'2026-01-01','Assigned',?,?,'ACTIVE')
                """, assigned, owner.farm(), barn, task, owner.user());

        UUID workerConv = conversation(worker);
        ask(worker, workerConv, "expenses", 403);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?",
                Integer.class, workerConv)).isZero();

        JsonNode ownerResult = ask(owner, conversation(owner), "expenses", 201).at("/data");
        assertThat(ownerResult.at("/data/items").size()).isEqualTo(1);
        assertThat(ownerResult.at("/data/items/0/id").asText()).isEqualTo(assigned.toString());
    }

    @Test
    void workerCannotReadOwnerSalePlans() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        UUID plan = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO sale_plans(id,farm_id,name,expected_sale_date,status,created_by)
                VALUES (?,?,?,'2026-03-01','PLANNED',?)
                """, plan, owner.farm(), "Future sale", owner.user());
        ask(worker, conversation(worker), "sale plans", 403);
        JsonNode result = ask(owner, conversation(owner), "sale plans", 201).at("/data");
        assertThat(result.at("/data/items/0/id").asText()).isEqualTo(plan.toString());
        assertThat(result.at("/data/items/0").has("createdBy")).isFalse();
        JsonNode detail = ask(owner, conversation(owner), "sale plan get " + plan, 201).at("/data/data");
        assertThat(detail.at("/estimate/currency").asText()).isEqualTo("VND");
        assertThat(detail.at("/estimate").has("reasons")).isFalse();
    }

    @Test
    void healthRecordsAndDiagnosisHistoryAreProjectedAndPreliminary() throws Exception {
        Actor owner = owner();
        UUID cattle = cattle(owner);
        UUID health = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO health_records(id,farm_id,cattle_id,observed_at,symptoms,severity,created_by)
                VALUES (?,?,?,'2026-01-01 08:00','Rash','MODERATE',?)
                """, health, owner.farm(), cattle, owner.user());
        UUID diagnosis = diagnosis(owner, cattle);
        UUID conversation = conversation(owner);
        JsonNode healthList = ask(owner, conversation, "health records", 201).at("/data");
        assertThat(healthList.at("/data/items/0/id").asText()).isEqualTo(health.toString());
        assertThat(healthList.at("/data/items/0").has("createdBy")).isFalse();
        assertThat(ask(owner, conversation, "health get " + health, 201)
                .at("/data/data/cattleId").asText()).isEqualTo(cattle.toString());
        JsonNode history = ask(owner, conversation, "diagnosis history " + cattle, 201).at("/data");
        assertThat(history.at("/data/items/0/id").asText()).isEqualTo(diagnosis.toString());
        assertThat(history.at("/data/items/0/preliminary").asBoolean()).isTrue();
        assertThat(history.at("/data/items/0").has("imageObjectKey")).isFalse();
    }

    @Test
    void crossFarmDiagnosisHistoryCannotRevealForeignCattle() throws Exception {
        Actor first = owner();
        Actor foreign = owner();
        UUID cattle = cattle(foreign);
        UUID conversation = conversation(first);
        ask(first, conversation, "diagnosis history " + cattle, 403);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?",
                Integer.class, conversation)).isZero();
    }

    @Test
    void growthAndFcrReportsUseBoundedPeriodsWithoutRawRows() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        UUID batch = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO production_batches(id,farm_id,name,start_date,status)
                VALUES (?,?,?,'2026-01-01','ACTIVE')
                """, batch, owner.farm(), "FCR batch " + batch);
        UUID conversation = conversation(owner);
        JsonNode growth = ask(owner, conversation, "growth report", 201).at("/data/data");
        assertThat(growth.at("/from").asText()).isEqualTo("2026-01-01");
        assertThat(growth.at("/to").asText()).isEqualTo("2026-02-01");
        assertThat(growth.has("farmId")).isFalse();
        ask(owner, conversation, "growth too wide", 400);
        ask(worker, conversation(worker), "growth report", 403);

        JsonNode fcr = ask(owner, conversation, "fcr summary " + batch, 201).at("/data/data");
        assertThat(fcr.has("reasons")).isTrue();
        assertThat(fcr.has("boundaries")).isFalse();
        assertThat(ask(worker, conversation(worker), "fcr summary " + batch, 201).at("/data/data"))
                .isEqualTo(fcr);
        ask(owner, conversation, "fcr summary", 400);
    }

    @Test
    void scopedHeadcountNeverIncludesFarmTotals() throws Exception {
        Actor owner = owner();
        Actor foreign = owner();
        Actor worker = worker(owner);
        UUID conversation = conversation(owner);
        UUID barn = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,10,'ACTIVE')",
                barn, owner.farm(), "Vỗ béo B2");
        String batchSql = """
                INSERT INTO production_batches(id,farm_id,name,start_date,status)
                VALUES (?,?,?,'2026-01-01','ACTIVE')
                """;
        jdbc.update(batchSql, UUID.randomUUID(), foreign.farm(), "Z99");
        jdbc.update(batchSql, UUID.randomUUID(), foreign.farm(), "Lô Brahman · 09/12");
        // The ordinary report orders by batch UUID and truncates before this eleventh group.
        UUID lot = UUID.randomUUID();
        for (int i = 0; i <= 10; i++) {
            UUID batch = i < 10 ? new UUID(0, i + 1) : lot;
            jdbc.update(batchSql, batch, owner.farm(), i < 10 ? "Other " + i : "Lô Brahman · 09/12");
            jdbc.update("UPDATE cattle SET production_batch_id=? WHERE farm_id=? AND id=?",
                    batch, owner.farm(), cattle(owner));
        }
        jdbc.update("UPDATE cattle SET production_batch_id=?,deleted_at=now() WHERE farm_id=? AND id=?",
                lot, owner.farm(), cattle(owner));

        JsonNode answer = ask(owner, conversation, LOT_COUNT, 201).path("data");
        assertThat(answer.path("kind").asText()).isEqualTo("READ");
        assertThat(answer.path("answered").asBoolean()).isTrue();
        assertThat(answer.at("/data/byProductionBatch").size()).isOne();
        assertThat(answer.at("/data/byProductionBatch/0/id").asText()).isEqualTo(lot.toString());
        assertThat(answer.at("/data/byProductionBatch/0/cattleCount").asLong()).isOne();
        assertThat(answer.path("data").has("activeCattleCount")).isFalse();
        assertThat(answer.path("data").has("totalCattleCount")).isFalse();

        JsonNode wrong = ask(owner, conversation, WRONG_DIMENSION, 201).path("data");
        assertThat(wrong.path("kind").asText()).isEqualTo("CLARIFICATION");
        assertThat(wrong.path("content").asText()).contains("B2");
        assertThat(wrong.hasNonNull("data")).isFalse();
        JsonNode empty = ask(owner, conversation, BARN_FOLLOW_UP, 201).at("/data/data/byBarn/0");
        assertThat(empty.path("id").asText()).isEqualTo(barn.toString());
        assertThat(empty.path("cattleCount").asLong(-1)).isZero();
        assertThat(ask(owner, conversation, UNKNOWN_LOT, 201).at("/data/kind").asText())
                .isEqualTo("CLARIFICATION");
        ask(worker, conversation(worker), LOT_COUNT, 403);
    }

    @Test
    void ownerCanReadBoundedUc12ReportsThroughAgentButWorkerCannot() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        UUID cattle = cattle(owner);
        UUID healthId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO health_records(id,farm_id,cattle_id,observed_at,symptoms,severity,note,created_by)
                VALUES (?,?,?,'2026-01-12 08:30','Cough','MODERATE','private note',?)
                """, healthId, owner.farm(), cattle, owner.user());
        UUID barn = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,10,'ACTIVE')",
                barn, owner.farm(), "Agent report barn " + barn);
        UUID feedType = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO feed_types(id,farm_id,name,unit,kg_per_unit,reference_price,status)
                VALUES (?,?,?,'kg',1,2,'ACTIVE')
                """, feedType, owner.farm(), "Agent report feed " + feedType);
        UUID logId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO daily_feed_logs(id,farm_id,barn_id,feed_type_id,fed_at,quantity,unit,unit_price,
                    quantity_kg,cost_amount,status,void_reason,voided_by,voided_at,created_by)
                VALUES (?,?,?,?,'2026-01-12 08:00',3,'kg',2,3,6,'ACTIVE',NULL,NULL,NULL,?)
                """, logId, owner.farm(), barn, feedType, owner.user());

        UUID ownerConversation = conversation(owner);
        JsonNode herd = ask(owner, ownerConversation, "herd report", 201).at("/data/data");
        assertThat(herd.path("activeCattleCount").asLong()).isEqualTo(1);
        assertThat(herd.has("farmId")).isFalse();
        assertThat(herd.at("/byBarn/0/unassigned").asBoolean()).isTrue();

        JsonNode healthReport = ask(owner, ownerConversation, "health report", 201).at("/data/data");
        assertThat(healthReport.path("observationCount").asLong()).isEqualTo(1);
        assertThat(healthReport.at("/bySeverity/1/count").asLong()).isEqualTo(1);
        assertThat(healthReport.at("/observations/items/0/id").asText()).isEqualTo(healthId.toString());
        assertThat(healthReport.at("/observations/items/0").has("note")).isFalse();
        ask(owner, ownerConversation, "health report too wide", 400);

        JsonNode feedingReport = ask(owner, ownerConversation, "feeding report", 201).at("/data/data");
        assertThat(feedingReport.path("activeLogCount").asLong()).isEqualTo(1);
        assertThat(feedingReport.path("totalCost").decimalValue()).isEqualByComparingTo("6.00");
        assertThat(feedingReport.at("/logs/items/0/id").asText()).isEqualTo(logId.toString());
        assertThat(feedingReport.at("/logs/items/0").has("unitPrice")).isFalse();
        assertThat(feedingReport.at("/logs/items/0").has("note")).isFalse();
        ask(owner, ownerConversation, "feeding report too wide", 400);

        UUID workerConversation = conversation(worker);
        ask(worker, workerConversation, "herd report", 403);
        ask(worker, workerConversation, "health report", 403);
        ask(worker, workerConversation, "feeding report", 403);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?",
                Integer.class, workerConversation)).isZero();
    }

    @Test
    void workerCannotReadSaleTransactionsThroughAgent() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        ask(worker, conversation(worker), "sale transactions", 403);
        JsonNode response = ask(owner, conversation(owner), "sale transactions", 201).at("/data/data");
        assertThat(response.path("items").size()).isZero();
    }

    private UUID cattle(Actor actor) {
        UUID cattle = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("""
                    INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date,status)
                    VALUES (?,?,?,'Brahman','MALE','2024-01-01','ACTIVE')
                    """, cattle, actor.farm(), "report-" + cattle);
            jdbc.update("""
                    INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,
                        initial_weight_kg,initial_health_status,created_by)
                    VALUES (?,?,?,'Test intake','2024-01-01',0,100,'Healthy',?)
                    """, UUID.randomUUID(), actor.farm(), cattle, actor.user());
        });
        return cattle;
    }

    private UUID diagnosis(Actor actor, UUID cattle) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO diagnosis_previews(id,farm_id,cattle_id,created_by,result,image_sha256,
                                               media_type,image_object_key,created_at,expires_at,next_cleanup_at,
                                               state,version,attempt_token,diagnosis_id)
                VALUES (?,?,?,?,?::jsonb,?,'image/jpeg',?,now(),now()+interval '1 hour',
                        now()+interval '1 hour','SAVED',1,?,?)
                """, id, actor.farm(), cattle, actor.user(), "{}", "a".repeat(64),
                "farms/" + actor.farm() + "/diagnosis-previews/" + id + "/" + "a".repeat(64) + ".jpg",
                UUID.randomUUID(), id);
        jdbc.update("""
                INSERT INTO diagnosis_records(id,farm_id,cattle_id,preview_id,created_by,image_object_key,
                                              media_type,predicted_label,confidence,model_version,disease_name,
                                              description,is_healthy,processing_time_ms,disclaimer,analyzed_at)
                VALUES (?,?,?,?,?,'private/key','image/jpeg','LSD',90,'test','Lumpy skin disease',
                        'Preliminary visual signal',false,5,'Consult a veterinarian',now())
                """, id, actor.farm(), cattle, id, actor.user());
        return id;
    }
}
