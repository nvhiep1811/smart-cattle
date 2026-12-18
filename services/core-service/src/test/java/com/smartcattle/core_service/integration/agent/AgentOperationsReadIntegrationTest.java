package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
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
class AgentOperationsReadIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanupSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @TestConfiguration
    static class PlannerFixture {
        @Bean @Primary AgentIntentPlanner agentIntentPlannerFixture() {
            return prompt -> {
                if (prompt.equals("feeding list")) return read("feeding.schedule.list", null);
                if (prompt.startsWith("feeding get ")) return read("feeding.schedule.get", prompt.substring(12));
                if (prompt.equals("inbox")) return new AgentIntent(ReplyKind.READ, "notifications.list",
                        null, null, null, null, true, null);
                if (prompt.equals("care list")) return read("care.schedule.list", null);
                if (prompt.startsWith("care get ")) return read("care.schedule.get", prompt.substring(9));
                if (prompt.equals("vaccination list")) return read("vaccination.schedule.list", null);
                if (prompt.equals("feeding logs")) return read("feeding.log.list", null);
                if (prompt.startsWith("feeding log ")) return read("feeding.log.get", prompt.substring(12));
                if (prompt.equals("care records")) return read("care.record.list", null);
                if (prompt.startsWith("care record ")) return read("care.record.get", prompt.substring(12));
                if (prompt.equals("vaccination records")) return read("vaccination.record.list", null);
                if (prompt.startsWith("vaccination record ")) return read("vaccination.record.get", prompt.substring(19));
                if (prompt.equals("work list") || prompt.contains("hôm nay") || prompt.contains("today"))
                    return read("work.list", null);
                if (prompt.startsWith("work get ")) return read("work.get", prompt.substring(9));
                if (prompt.equals("all feeding")) return new AgentIntent(ReplyKind.READ,
                        "feeding.schedule.list", null, "all", null, null, null, null);
                return new AgentIntent("none", null, null);
            };
        }

        private static AgentIntent read(String tool, String resourceId) {
            return new AgentIntent(ReplyKind.READ, tool, resourceId, null, null, null, null, null);
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired EntityManager entityManager;

    record Actor(UUID user, UUID farm, UUID membership, String bearer) { }

    private Actor owner() throws Exception {
        String name = "opread_" + UUID.randomUUID().toString().replace("-", "");
        JsonNode data = json.readTree(mvc.perform(post("/test/farms")
                        .with(request -> { request.setRemoteAddr(name); return request; })
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("username", name,
                                "email", name + "@example.test", "password", "StrongPass!123",
                                "farmName", name))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        UUID user = UUID.fromString(data.at("/user/id").asText());
        UUID farm = UUID.fromString(data.at("/user/memberships/0/farmId").asText());
        UUID membership = jdbc.queryForObject("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?",
                UUID.class, farm, user);
        return new Actor(user, farm, membership, "Bearer " + data.path("token").asText());
    }

    private Actor worker(Actor owner) throws Exception {
        Actor identity = owner();
        UUID membership = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status)
                VALUES (?,?,?,'FIELD_WORKER','ACTIVE')
                """, membership, owner.farm(), identity.user());
        entityManager.clear();
        return new Actor(identity.user(), owner.farm(), membership, identity.bearer());
    }

    private UUID feedingSchedule(Actor owner, UUID assignee) {
        UUID barn = UUID.randomUUID();
        UUID feedType = UUID.randomUUID();
        UUID schedule = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,10,'ACTIVE')",
                barn, owner.farm(), "Agent barn " + barn);
        jdbc.update("""
                INSERT INTO feed_types(id,farm_id,name,unit,reference_price,status)
                VALUES (?,?,?,'kg',1,'ACTIVE')
                """, feedType, owner.farm(), "Hay " + feedType);
        jdbc.update("""
                INSERT INTO feeding_schedules(id,farm_id,barn_id,feed_type_id,planned_quantity,scheduled_time,
                                              start_date,frequency,assigned_membership_id,status,created_by)
                VALUES (?,?,?,?,1,'08:00','2026-01-01','DAILY',?,'PLANNED',?)
                """, schedule, owner.farm(), barn, feedType, assignee, owner.user());
        return schedule;
    }

    private UUID careSchedule(Actor owner, UUID assignee) {
        UUID barn = UUID.randomUUID();
        UUID schedule = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,10,'ACTIVE')",
                barn, owner.farm(), "Care barn " + barn);
        jdbc.update("""
                INSERT INTO care_schedules(id,farm_id,barn_id,task_content,scheduled_at,priority,
                                           assigned_membership_id,status,created_by)
                VALUES (?,?,?,'Inspect cattle','2026-01-01 08:00','NORMAL',?,'PLANNED',?)
                """, schedule, owner.farm(), barn, assignee, owner.user());
        return schedule;
    }

    private UUID vaccinationSchedule(Actor owner, UUID assignee) {
        UUID schedule = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO vaccination_schedules(id,farm_id,target_scope,vaccine_name,prevented_disease,
                                                  planned_dosage,scheduled_date,assigned_membership_id,status,created_by)
                VALUES (?,?,'FARM','Vaccine','Disease','1 dose','2026-01-01',?,'PLANNED',?)
                """, schedule, owner.farm(), assignee, owner.user());
        return schedule;
    }

    private UUID workTask(Actor owner, UUID assignee) {
        UUID task = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO work_tasks(id,farm_id,scheduled_at,assigned_membership_id,status,created_by,
                                       title,due_at,priority)
                VALUES (?,?,'2026-01-01 08:00',?,'PLANNED',?,'Inspect fence','2026-01-01 09:00','NORMAL')
                """, task, owner.farm(), assignee, owner.user());
        return task;
    }

    private UUID conversation(Actor actor) throws Exception {
        String response = mvc.perform(post("/agent/conversations")
                        .with(request -> { request.setRemoteAddr(actor.user().toString()); return request; })
                        .header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(response).at("/data/id").asText());
    }

    private JsonNode ask(Actor actor, UUID conversation, String prompt, int expected) throws Exception {
        String response = mvc.perform(post("/agent/conversations/" + conversation + "/messages")
                        .header("Idempotency-Key", AgentRetryTestFixtures.key())
                        .with(request -> { request.setRemoteAddr(actor.user().toString()); return request; })
                        .header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("content", prompt))))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return json.readTree(response);
    }

    @Test
    void workerSeesOnlyAssignedSchedulesAndOwnInbox() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        Actor other = worker(owner);
        UUID own = feedingSchedule(owner, worker.membership());
        feedingSchedule(owner, other.membership());
        UUID ownNotification = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority)
                VALUES (?,?,?,'WORK','Assigned task','Feed cattle','NORMAL')
                """, ownNotification, worker.user(), owner.farm());
        jdbc.update("""
                INSERT INTO notifications(id,recipient_user_id,farm_id,type,title,content,priority)
                VALUES (?,?,?,'WORK','Private task','Other worker','NORMAL')
                """, UUID.randomUUID(), other.user(), owner.farm());
        UUID conversation = conversation(worker);

        JsonNode schedules = ask(worker, conversation, "feeding list", 201).at("/data");
        assertThat(schedules.at("/data/items").size()).isEqualTo(1);
        assertThat(schedules.at("/data/items/0/id").asText()).isEqualTo(own.toString());
        assertThat(schedules.at("/sources/0/resourceId").asText()).isEqualTo(own.toString());
        assertThat(schedules.at("/data/items/0").has("createdBy")).isFalse();

        JsonNode inbox = ask(worker, conversation, "inbox", 201).at("/data");
        assertThat(inbox.at("/data/items").size()).isEqualTo(1);
        assertThat(inbox.at("/data/items/0/id").asText()).isEqualTo(ownNotification.toString());
        assertThat(jdbc.queryForObject("SELECT read_at IS NULL FROM notifications WHERE id=?",
                Boolean.class, ownNotification)).isTrue();
    }

    @Test
    void crossFarmResourceIdDoesNotLeak() throws Exception {
        Actor first = owner();
        Actor second = owner();
        UUID foreign = feedingSchedule(second, second.membership());
        UUID conversation = conversation(first);
        ask(first, conversation, "feeding get " + foreign, 404);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?",
                Integer.class, conversation)).isZero();
    }

    @Test
    void listCapsAtTenAndRejectsUnboundedRequest() throws Exception {
        Actor owner = owner();
        for (int i = 0; i < 12; i++) feedingSchedule(owner, owner.membership());
        UUID conversation = conversation(owner);
        JsonNode listed = ask(owner, conversation, "feeding list", 201).at("/data");
        assertThat(listed.at("/data/items").size()).isEqualTo(10);
        assertThat(listed.path("sources").size()).isEqualTo(10);
        ask(owner, conversation, "all feeding", 400);
    }

    @Test
    void todayFiltersBeforeTheLimitAndPreservesWorkerVisibility(@Autowired OperationsClock clock) throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        UUID chat = conversation(worker);
        var day = clock.now().toLocalDate().atStartOfDay();
        for (int i = 0; i < 12; i++) {
            UUID id = workTask(owner, worker.membership());
            jdbc.update("update work_tasks set scheduled_at=?, due_at=? where id=?", day.minusDays(1), day.minusHours(1), id);
        }
        assertThat(ask(worker, chat, "Việc hôm nay", 201).at("/data/data/items").size()).isZero();
        for (int hour : new int[]{15, 14, 13, 12, 24, 1}) {
            UUID id = workTask(owner, hour == 1 ? owner.membership() : worker.membership());
            jdbc.update("update work_tasks set title=?, scheduled_at=?, due_at=? where id=?",
                    "Check " + hour, day.plusHours(hour), day.plusHours(hour + 1), id);
        }
        for (String question : new String[]{"Tối đa ba việc hôm nay", "Show at most 3 tasks today"}) {
            var result = ask(worker, chat, question, 201).at("/data");
            assertThat(result.at("/data/items").size()).isEqualTo(3);
            assertThat(result.at("/data/items/0/title").asText()).isEqualTo("Check 12");
            assertThat(result.at("/data/page/totalElements").asInt()).isEqualTo(4);
            assertThat(result.path("sources").size()).isEqualTo(3);
        }
    }

    @Test
    void otherSchedulesAndWorkRespectWorkerAssignment() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        Actor other = worker(owner);
        UUID ownCare = careSchedule(owner, worker.membership());
        UUID otherCare = careSchedule(owner, other.membership());
        UUID ownVaccination = vaccinationSchedule(owner, worker.membership());
        vaccinationSchedule(owner, other.membership());
        UUID ownWork = workTask(owner, worker.membership());
        UUID otherWork = workTask(owner, other.membership());
        UUID conversation = conversation(worker);

        assertThat(ask(worker, conversation, "care list", 201).at("/data/data/items/0/id").asText())
                .isEqualTo(ownCare.toString());
        assertThat(ask(worker, conversation, "vaccination list", 201).at("/data/data/items/0/id").asText())
                .isEqualTo(ownVaccination.toString());
        JsonNode work = ask(worker, conversation, "work list", 201).at("/data/data/items/0");
        assertThat(work.path("id").asText()).isEqualTo(ownWork.toString());
        assertThat(work.has("createdBy")).isFalse();
        ask(worker, conversation, "care get " + otherCare, 404);
        ask(worker, conversation, "work get " + otherWork, 404);
    }

    @Test
    void resultRecordsAreProjectedAndCrossFarmIdsDoNotLeak() throws Exception {
        Actor first = owner();
        Actor second = owner();
        UUID firstSchedule = feedingSchedule(first, first.membership());
        UUID secondSchedule = feedingSchedule(second, second.membership());
        UUID firstFeed = feedingLog(first, firstSchedule);
        UUID secondFeed = feedingLog(second, secondSchedule);
        UUID firstCare = careRecord(first, careSchedule(first, first.membership()));
        UUID conversation = conversation(first);

        JsonNode feeds = ask(first, conversation, "feeding logs", 201).at("/data");
        assertThat(feeds.at("/data/items/0/id").asText()).isEqualTo(firstFeed.toString());
        assertThat(feeds.at("/sources/0/resourceId").asText()).isEqualTo(firstFeed.toString());
        assertThat(feeds.at("/data/items/0").has("unitPrice")).isFalse();
        assertThat(feeds.at("/data/items/0").has("costAmount")).isFalse();
        assertThat(ask(first, conversation, "care records", 201).at("/data/data/items/0/id").asText())
                .isEqualTo(firstCare.toString());
        ask(first, conversation, "feeding log " + secondFeed, 404);
    }

    @Test
    void vaccinationRecordsUseFarmPolicyAndProjectFields() throws Exception {
        Actor first = owner();
        Actor second = owner();
        UUID own = vaccinationRecord(first);
        UUID foreign = vaccinationRecord(second);
        UUID conversation = conversation(first);
        JsonNode listed = ask(first, conversation, "vaccination records", 201).at("/data");
        assertThat(listed.at("/data/items/0/id").asText()).isEqualTo(own.toString());
        assertThat(listed.at("/data/items/0").has("createdBy")).isFalse();
        assertThat(listed.at("/sources/0/resourceId").asText()).isEqualTo(own.toString());
        ask(first, conversation, "vaccination record " + foreign, 404);
    }

    private UUID vaccinationRecord(Actor actor) {
        UUID cattle = UUID.randomUUID();
        UUID record = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("""
                    INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date,status)
                    VALUES (?,?,?,'Brahman','MALE','2024-01-01','ACTIVE')
                    """, cattle, actor.farm(), "agent-" + cattle);
            jdbc.update("""
                    INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,
                        initial_weight_kg,initial_health_status,created_by)
                    VALUES (?,?,?,'Test intake','2024-01-01',0,100,'Healthy',?)
                    """, UUID.randomUUID(), actor.farm(), cattle, actor.user());
            jdbc.update("""
                    INSERT INTO vaccination_records(id,farm_id,cattle_id,vaccine_name,dosage,vaccinated_at,created_by)
                    VALUES (?,?,?,'Vaccine','1 dose','2026-01-01 08:00',?)
                    """, record, actor.farm(), cattle, actor.user());
        });
        return record;
    }

    private UUID feedingLog(Actor actor, UUID schedule) {
        UUID log = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO daily_feed_logs(id,farm_id,barn_id,feed_type_id,fed_at,quantity,
                                            unit,unit_price,cost_amount,status,created_by)
                SELECT ?,farm_id,barn_id,feed_type_id,'2026-01-01 08:00',1,
                       'kg',1,1,'ACTIVE',? FROM feeding_schedules WHERE id=?
                """, log, actor.user(), schedule);
        return log;
    }

    private UUID careRecord(Actor actor, UUID schedule) {
        UUID record = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO care_records(id,farm_id,barn_id,schedule_id,performed_at,content,result,created_by)
                SELECT ?,farm_id,barn_id,id,'2026-01-01 08:00','Inspect','Healthy',?
                FROM care_schedules WHERE id=?
                """, record, actor.user(), schedule);
        return record;
    }
}
