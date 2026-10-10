package com.smartcattle.core_service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.AgentActionDraftChoice;
import com.smartcattle.core_service.domain.agent.AgentActionDraftPlanner;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.junit.jupiter.api.AfterAll;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.flyway.default-schema=phase3a3b_draft_verify",
        "spring.jpa.properties.hibernate.default_schema=phase3a3b_draft_verify",
        "spring.datasource.hikari.schema=phase3a3b_draft_verify",
        "APP_AGENT_ACTIONS_ENABLED=true"})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AgentActionDraftIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanupSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    private static final AtomicInteger IP = new AtomicInteger();
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entityManager;
    @MockitoBean AgentActionDraftPlanner planner;

    record Actor(String token, UUID farmId, UUID userId) { }

    @Test
    void workerCanDraftAndExecuteExplicitCareRecordOnce() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        UUID conversation = conversation(worker);
        UUID cattleId = cattle(owner, "ACTUAL-" + UUID.randomUUID());
        LocalDateTime at = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"))
                .minusHours(1).withSecond(0).withNano(0);
        String prompt = "Ghi nhận chăm sóc bò " + cattleId + " lúc "
                + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                + " nội dung kiểm tra móng, kết quả bình thường";
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "care_record.create", json.readTree(json.writeValueAsString(Map.of(
                        "cattleId", cattleId.toString(), "performedAt", at.toString(),
                        "content", "kiểm tra móng", "result", "bình thường")))));

        JsonNode preview = json.readTree(draft(worker, conversation, prompt, 201)).path("data");
        assertThat(preview.path("kind").asText()).isEqualTo("PROPOSAL");
        UUID proposalId = UUID.fromString(preview.at("/proposal/proposalId").asText());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_records WHERE farm_id=?",
                Integer.class, owner.farmId())).isZero();
        action(worker, proposalId, "confirm");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_records WHERE farm_id=?",
                Integer.class, owner.farmId())).isZero();
        UUID recordId = UUID.fromString(action(worker, proposalId, "execute")
                .at("/data/executionResult/resourceId").asText());
        assertThat(action(worker, proposalId, "execute").at("/data/executionResult/resourceId").asText())
                .isEqualTo(recordId.toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_records WHERE farm_id=?",
                Integer.class, owner.farmId())).isEqualTo(1);
    }

    @Test
    void workerCareRecordRequiresObservedResult() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        UUID conversation = conversation(worker);
        UUID cattleId = cattle(owner, "ACTUAL-" + UUID.randomUUID());
        LocalDateTime at = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"))
                .minusHours(1).withSecond(0).withNano(0);
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "care_record.create", json.readTree(json.writeValueAsString(Map.of(
                        "cattleId", cattleId.toString(), "performedAt", at.toString(),
                        "content", "kiểm tra móng")))));
        String prompt = "Ghi nhận chăm sóc bò " + cattleId + " lúc "
                + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                + " nội dung kiểm tra móng";
        assertThat(json.readTree(draft(worker, conversation, prompt, 201)).at("/data/kind").asText())
                .isEqualTo("CLARIFICATION");
        assertThat(count("agent_action_proposals", conversation)).isZero();
    }

    @Test
    void workerCanRecordExplicitFeedingOnce() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        UUID conversation = conversation(worker);
        UUID barnId = UUID.randomUUID();
        UUID feedTypeId = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,10,'ACTIVE')",
                barnId, owner.farmId(), "B-" + barnId);
        jdbc.update("INSERT INTO feed_types(id,farm_id,name,unit,reference_price,status) "
                        + "VALUES (?,?,?,'kg',1000,'ACTIVE')",
                feedTypeId, owner.farmId(), "F-" + feedTypeId);
        LocalDateTime at = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"))
                .minusHours(1).withSecond(0).withNano(0);
        String prompt = "Ghi nhận cho ăn tại chuồng " + barnId + " loại thức ăn " + feedTypeId
                + " lúc " + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                + " số lượng 5";
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "feeding_log.create", json.readTree(json.writeValueAsString(Map.of(
                        "barnId", barnId.toString(), "feedTypeId", feedTypeId.toString(),
                        "actualQuantity", 5, "fedAt", at.toString())))));
        JsonNode preview = json.readTree(draft(worker, conversation, prompt, 201)).path("data");
        assertThat(preview.path("kind").asText()).isEqualTo("PROPOSAL");
        UUID proposalId = UUID.fromString(preview.at("/proposal/proposalId").asText());
        action(worker, proposalId, "confirm");
        UUID recordId = UUID.fromString(action(worker, proposalId, "execute")
                .at("/data/executionResult/resourceId").asText());
        assertThat(action(worker, proposalId, "execute").at("/data/executionResult/resourceId").asText())
                .isEqualTo(recordId.toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM daily_feed_logs WHERE farm_id=?",
                Integer.class, owner.farmId())).isEqualTo(1);
    }

    @Test
    void workerCanRecordExplicitVaccinationOnce() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        UUID conversation = conversation(worker);
        UUID cattleId = cattle(owner, "ACTUAL-" + UUID.randomUUID());
        LocalDateTime at = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"))
                .minusHours(1).withSecond(0).withNano(0);
        String prompt = "Ghi nhận tiêm phòng bò " + cattleId + " lúc "
                + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                + " vaccine LSD-Vax liều 2 ml";
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "vaccination_record.create", json.readTree(json.writeValueAsString(Map.of(
                        "cattleId", cattleId.toString(), "vaccineName", "LSD-Vax",
                        "dosage", "2 ml", "vaccinatedAt", at.toString())))));
        JsonNode preview = json.readTree(draft(worker, conversation, prompt, 201)).path("data");
        assertThat(preview.path("kind").asText()).isEqualTo("PROPOSAL");
        UUID proposalId = UUID.fromString(preview.at("/proposal/proposalId").asText());
        action(worker, proposalId, "confirm");
        UUID recordId = UUID.fromString(action(worker, proposalId, "execute")
                .at("/data/executionResult/resourceId").asText());
        assertThat(action(worker, proposalId, "execute").at("/data/executionResult/resourceId").asText())
                .isEqualTo(recordId.toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_records WHERE farm_id=?",
                Integer.class, owner.farmId())).isEqualTo(1);
    }

    @Test
    void actualRecordWithoutQuantityOrDoseOnlyClarifies() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        UUID conversation = conversation(worker);
        UUID barnId = UUID.randomUUID();
        UUID feedTypeId = UUID.randomUUID();
        LocalDateTime at = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"))
                .minusHours(1).withSecond(0).withNano(0);
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "feeding_log.create", json.readTree(json.writeValueAsString(Map.of(
                        "barnId", barnId.toString(), "feedTypeId", feedTypeId.toString(),
                        "fedAt", at.toString())))));
        String feedPrompt = "Ghi nhận cho ăn tại chuồng " + barnId + " loại thức ăn " + feedTypeId
                + " lúc " + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        assertThat(json.readTree(draft(worker, conversation, feedPrompt, 201)).at("/data/kind").asText())
                .isEqualTo("CLARIFICATION");

        UUID cattleId = UUID.randomUUID();
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "vaccination_record.create", json.readTree(json.writeValueAsString(Map.of(
                        "cattleId", cattleId.toString(), "vaccineName", "LSD-Vax",
                        "vaccinatedAt", at.toString())))));
        String vaccinationPrompt = "Ghi nhận tiêm phòng bò " + cattleId + " lúc "
                + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) + " vaccine LSD-Vax";
        assertThat(json.readTree(draft(worker, conversation, vaccinationPrompt, 201))
                .at("/data/kind").asText()).isEqualTo("CLARIFICATION");
        assertThat(count("agent_action_proposals", conversation)).isZero();
    }

    @Test
    void workerAssignedCareRecordRejectsOtherUserAndChangedSchedule() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        Actor other = worker(owner);
        UUID conversation = conversation(worker);
        UUID cattleId = cattle(owner, "ACTUAL-" + UUID.randomUUID());
        UUID memberId = jdbc.queryForObject("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?",
                UUID.class, owner.farmId(), worker.userId());
        UUID otherMember = jdbc.queryForObject("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?",
                UUID.class, owner.farmId(), other.userId());
        LocalDateTime at = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"))
                .minusHours(1).withSecond(0).withNano(0);
        String scheduleBody = mvc.perform(post("/care-schedules")
                        .header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId())
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("cattleId", cattleId,
                                "taskContent", "kiểm tra móng", "scheduledAt", future().toString(),
                                "priority", "NORMAL", "assignedMembershipId", memberId, "durationMinutes", 30))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID scheduleId = UUID.fromString(json.readTree(scheduleBody).at("/data/id").asText());
        jdbc.update("UPDATE care_schedules SET scheduled_at=? WHERE id=?", at.minusMinutes(10), scheduleId);
        String prompt = "Ghi nhận chăm sóc bò " + cattleId + " theo lịch " + scheduleId + " lúc "
                + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                + " nội dung kiểm tra móng, kết quả bình thường";
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "care_record.create", json.readTree(json.writeValueAsString(Map.of(
                        "cattleId", cattleId.toString(), "scheduleId", scheduleId.toString(),
                        "performedAt", at.toString(), "content", "kiểm tra móng",
                        "result", "bình thường")))));
        UUID proposalId = UUID.fromString(json.readTree(draft(worker, conversation, prompt, 201))
                .at("/data/proposal/proposalId").asText());
        action(worker, proposalId, "confirm");
        mvc.perform(post("/agent/action-proposals/{id}/execute", proposalId)
                        .header("Authorization", "Bearer " + other.token())
                        .header("X-Farm-Id", owner.farmId()))
                .andExpect(status().isNotFound());
        jdbc.update("UPDATE care_schedules SET assigned_membership_id=? WHERE id=?", otherMember, scheduleId);
        mvc.perform(post("/agent/action-proposals/{id}/execute", proposalId)
                        .header("Authorization", "Bearer " + worker.token())
                        .header("X-Farm-Id", owner.farmId()))
                .andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_records WHERE farm_id=?",
                Integer.class, owner.farmId())).isZero();
    }

    @Test
    void workerAssignedCareRecordCompletesItsScheduleOnce() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        UUID conversation = conversation(worker);
        UUID cattleId = cattle(owner, "ACTUAL-" + UUID.randomUUID());
        UUID memberId = jdbc.queryForObject("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?",
                UUID.class, owner.farmId(), worker.userId());
        UUID scheduleId = UUID.randomUUID();
        LocalDateTime at = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"))
                .minusHours(1).withSecond(0).withNano(0);
        jdbc.update("INSERT INTO care_schedules(id,farm_id,cattle_id,task_content,scheduled_at,priority,"
                        + "assigned_membership_id,status,created_by) "
                        + "VALUES (?,?,?,'kiểm tra móng',?,'NORMAL',?,'PLANNED',?)",
                scheduleId, owner.farmId(), cattleId, at.minusMinutes(10), memberId, owner.userId());
        String prompt = "Ghi nhận chăm sóc bò " + cattleId + " theo lịch " + scheduleId + " lúc "
                + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                + " nội dung kiểm tra móng, kết quả bình thường";
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "care_record.create", json.readTree(json.writeValueAsString(Map.of(
                        "cattleId", cattleId.toString(), "scheduleId", scheduleId.toString(),
                        "performedAt", at.toString(), "content", "kiểm tra móng",
                        "result", "bình thường")))));
        UUID proposalId = UUID.fromString(json.readTree(draft(worker, conversation, prompt, 201))
                .at("/data/proposal/proposalId").asText());
        action(worker, proposalId, "confirm");
        action(worker, proposalId, "execute");
        action(worker, proposalId, "execute");
        assertThat(jdbc.queryForObject("SELECT status FROM care_schedules WHERE id=?", String.class,
                scheduleId)).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_records WHERE schedule_id=?",
                Integer.class, scheduleId)).isEqualTo(1);
    }

    @Test
    void completedVaccinationTargetRejectsExecutionWithoutNewRecord() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        UUID conversation = conversation(worker);
        UUID cattleId = cattle(owner, "ACTUAL-" + UUID.randomUUID());
        UUID memberId = jdbc.queryForObject("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?",
                UUID.class, owner.farmId(), worker.userId());
        UUID scheduleId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        LocalDateTime at = LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"))
                .minusHours(1).withSecond(0).withNano(0);
        jdbc.update("INSERT INTO vaccination_schedules(id,farm_id,target_scope,vaccine_name,prevented_disease,"
                        + "planned_dosage,scheduled_date,assigned_membership_id,status,created_by) "
                        + "VALUES (?,?,'CATTLE','LSD-Vax','LSD','2 ml',?,?,'PLANNED',?)",
                scheduleId, owner.farmId(), at.toLocalDate(), memberId, owner.userId());
        jdbc.update("INSERT INTO vaccination_targets(id,farm_id,schedule_id,cattle_id,selected,status) "
                        + "VALUES (?,?,?,?,true,'PENDING')",
                targetId, owner.farmId(), scheduleId, cattleId);
        String prompt = "Ghi nhận tiêm phòng bò " + cattleId + " lịch " + scheduleId
                + " mục tiêu " + targetId + " lúc "
                + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                + " vaccine LSD-Vax liều 2 ml";
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "vaccination_record.create", json.readTree(json.writeValueAsString(Map.of(
                        "cattleId", cattleId.toString(), "scheduleId", scheduleId.toString(),
                        "targetId", targetId.toString(), "vaccineName", "LSD-Vax",
                        "dosage", "2 ml", "vaccinatedAt", at.toString())))));
        UUID proposalId = UUID.fromString(json.readTree(draft(worker, conversation, prompt, 201))
                .at("/data/proposal/proposalId").asText());
        action(worker, proposalId, "confirm");
        jdbc.update("UPDATE vaccination_targets SET status='COMPLETED' WHERE id=?", targetId);
        mvc.perform(post("/agent/action-proposals/{id}/execute", proposalId)
                        .header("Authorization", "Bearer " + worker.token())
                        .header("X-Farm-Id", owner.farmId()))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_records WHERE farm_id=?",
                Integer.class, owner.farmId())).isZero();
    }

    private Actor worker(Actor owner) throws Exception {
        Actor account = owner();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) "
                        + "VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), owner.farmId(), account.userId());
        entityManager.clear();
        return new Actor(account.token(), owner.farmId(), account.userId());
    }

    @Test
    void salePlanDraftConfirmsWithoutMutationAndExecutesOnce() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        UUID cattleId = cattle(owner, "SALE-" + UUID.randomUUID());
        LocalDate date = LocalDate.now().plusDays(15);
        String name = "Đợt A";
        String prompt = "Lập kế hoạch xuất bán " + name + " ngày " + date + " cho bò " + cattleId;
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "sale_plan.create", json.readTree(json.writeValueAsString(Map.of(
                        "name", name, "expectedSaleDate", date.toString(),
                        "items", List.of(Map.of("cattleId", cattleId.toString(),
                                "preparationStatus", "PLANNED")))))));

        JsonNode preview = json.readTree(draft(owner, conversation, prompt, 201)).path("data");
        assertThat(preview.path("kind").asText()).isEqualTo("PROPOSAL");
        assertThat(preview.path("message").asText()).contains("chưa thể ước tính doanh thu");
        UUID proposalId = UUID.fromString(preview.at("/proposal/proposalId").asText());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sale_plans WHERE farm_id=?", Integer.class,
                owner.farmId())).isZero();

        action(owner, proposalId, "confirm");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sale_plans WHERE farm_id=?", Integer.class,
                owner.farmId())).isZero();
        JsonNode executed = action(owner, proposalId, "execute");
        UUID planId = UUID.fromString(executed.at("/data/executionResult/resourceId").asText());
        assertThat(executed.at("/data/executionResult/resourceType").asText()).isEqualTo("SALE_PLAN");
        assertThat(action(owner, proposalId, "execute").at("/data/executionResult/resourceId").asText())
                .isEqualTo(planId.toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sale_plans WHERE farm_id=?", Integer.class,
                owner.farmId())).isEqualTo(1);
        String planBody = mvc.perform(get("/sale-plans/{id}", planId)
                        .header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(planBody).at("/data/estimate/totalExpectedRevenue").isNull()).isTrue();
    }

    @Test
    void salePlanRejectsInventedPriceAndDuplicateCattleBeforeProposal() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        UUID cattleId = cattle(owner, "SALE-" + UUID.randomUUID());
        LocalDate date = LocalDate.now().plusDays(15);
        String prompt = "Lập kế hoạch xuất bán Đợt A ngày " + date + " cho bò " + cattleId;
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "sale_plan.create", json.readTree(json.writeValueAsString(Map.of(
                        "name", "Đợt A", "expectedSaleDate", date.toString(),
                        "items", List.of(Map.of("cattleId", cattleId.toString(),
                                "expectedPricePerKg", 90000, "preparationStatus", "PLANNED")))))));
        assertThat(json.readTree(draft(owner, conversation, prompt, 201)).at("/data/kind").asText())
                .isEqualTo("CLARIFICATION");
        assertThat(count("agent_action_proposals", conversation)).isZero();

        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "sale_plan.create", json.readTree(json.writeValueAsString(Map.of(
                        "name", "Đợt A", "expectedSaleDate", date.toString(),
                        "items", List.of(Map.of("cattleId", cattleId.toString(), "preparationStatus", "PLANNED"),
                                Map.of("cattleId", cattleId.toString(), "preparationStatus", "PLANNED")))))));
        assertThat(json.readTree(draft(owner, conversation, prompt, 201)).at("/data/kind").asText())
                .isEqualTo("CLARIFICATION");
        assertThat(count("agent_action_proposals", conversation)).isZero();

        Actor other = owner();
        UUID foreignCattle = cattle(other, "SALE-" + UUID.randomUUID());
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "sale_plan.create", json.readTree(json.writeValueAsString(Map.of(
                        "name", "Đợt A", "expectedSaleDate", date.toString(),
                        "items", List.of(Map.of("cattleId", foreignCattle.toString(),
                                "preparationStatus", "PLANNED")))))));
        assertThat(json.readTree(draft(owner, conversation,
                "Lập kế hoạch xuất bán Đợt A ngày " + date + " cho bò " + foreignCattle, 201))
                .at("/data/kind").asText()).isEqualTo("CLARIFICATION");
        assertThat(count("agent_action_proposals", conversation)).isZero();
    }

    @Test
    void salePlanUsesOnlyExplicitWeightAndPriceForRevenue() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        UUID cattleId = cattle(owner, "SALE-" + UUID.randomUUID());
        LocalDate date = LocalDate.now().plusDays(15);
        String prompt = "Lập kế hoạch xuất bán Đợt C ngày " + date + " cho bò " + cattleId
                + " khối lượng 200 kg, đơn giá 90000 VND/kg";
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "sale_plan.create", json.readTree(json.writeValueAsString(Map.of(
                        "name", "Đợt C", "expectedSaleDate", date.toString(),
                        "items", List.of(Map.of("cattleId", cattleId.toString(),
                                "expectedWeightKg", 200, "expectedPricePerKg", 90000,
                                "preparationStatus", "PLANNED")))))));
        JsonNode preview = json.readTree(draft(owner, conversation, prompt, 201)).path("data");
        assertThat(preview.path("kind").asText()).isEqualTo("PROPOSAL");
        assertThat(preview.path("message").asText()).doesNotContain("chưa thể ước tính doanh thu");
        UUID proposalId = UUID.fromString(preview.at("/proposal/proposalId").asText());
        action(owner, proposalId, "confirm");
        UUID planId = UUID.fromString(action(owner, proposalId, "execute")
                .at("/data/executionResult/resourceId").asText());
        String body = mvc.perform(get("/sale-plans/{id}", planId)
                        .header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(body).at("/data/estimate/totalExpectedRevenue").decimalValue())
                .isEqualByComparingTo("18000000.00");
    }

    @Test
    void salePlanRejectsTwentyOneCattleAndOversizePayloadBeforeInsert() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        LocalDate date = LocalDate.now().plusDays(15);
        List<UUID> tooMany = IntStream.range(0, 21).mapToObj(index -> UUID.randomUUID()).toList();
        List<Map<String, String>> tooManyItems = tooMany.stream()
                .map(id -> Map.of("cattleId", id.toString(), "preparationStatus", "PLANNED"))
                .toList();
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "sale_plan.create", json.readTree(json.writeValueAsString(Map.of(
                        "name", "Đợt B", "expectedSaleDate", date.toString(), "items", tooManyItems)))));
        String prompt = "Lập kế hoạch xuất bán Đợt B ngày " + date + " cho bò "
                + String.join(" ", tooMany.stream().map(UUID::toString).toList());
        assertThat(json.readTree(draft(owner, conversation, prompt, 201)).at("/data/kind").asText())
                .isEqualTo("CLARIFICATION");
        assertThat(count("agent_action_proposals", conversation)).isZero();

        List<UUID> cattleIds = IntStream.range(0, 6)
                .mapToObj(index -> {
                    try {
                        return cattle(owner, "SALE-" + UUID.randomUUID());
                    } catch (Exception exception) {
                        throw new IllegalStateException(exception);
                    }
                }).toList();
        String note = "x".repeat(1400);
        List<Map<String, String>> items = cattleIds.stream().map(id -> Map.of(
                "cattleId", id.toString(), "preparationStatus", "PLANNED", "note", note)).toList();
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "sale_plan.create", json.readTree(json.writeValueAsString(Map.of(
                        "name", "Đợt B", "expectedSaleDate", date.toString(), "items", items)))));
        String largePrompt = "Lập kế hoạch xuất bán Đợt B ngày " + date + " cho bò "
                + String.join(" ", cattleIds.stream().map(UUID::toString).toList()) + " ghi chú " + note;
        draft(owner, conversation, largePrompt, 400);
        assertThat(count("agent_action_proposals", conversation)).isZero();
    }

    @Test
    void ownerDraftStoresProposalAndTwoMessagesButNeverCreatesCare() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        String code = "DRAFT-" + UUID.randomUUID();
        UUID cattle = cattle(owner, code);
        LocalDateTime at = future();
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.Propose(
                code, "Vệ sinh chuồng", at.toString(), "NORMAL", 30));

        String response = draft(owner, conversation, prompt(code, at), 201);
        JsonNode data = json.readTree(response).path("data");
        assertThat(data.path("kind").asText()).isEqualTo("PROPOSAL");
        assertThat(data.at("/proposal/proposedChanges/cattleId").asText()).isEqualTo(cattle.toString());
        assertThat(data.at("/proposal/confirmationStatus").asText()).isEqualTo("PENDING");
        assertThat(count("agent_action_proposals", conversation)).isEqualTo(1);
        assertThat(count("agent_messages", conversation)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM care_schedules WHERE farm_id=?", Integer.class,
                owner.farmId())).isZero();
    }

    @Test
    void missingDetailsAndClinicalPromptProduceSafeExchangeWithoutProposal() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.NoAction(
                AgentActionDraftChoice.Reason.MISSING_DETAILS,
                AgentActionDraftChoice.MissingField.SCHEDULED_AT));
        JsonNode missing = json.readTree(draft(owner, conversation, "Vệ sinh BO-01 ngày mai", 201)).path("data");
        assertThat(missing.path("kind").asText()).isEqualTo("CLARIFICATION");
        assertThat(missing.path("proposal").isNull()).isTrue();
        assertThat(missing.path("message").asText()).containsIgnoringCase("ngày");

        String code = "DRAFT-" + UUID.randomUUID();
        cattle(owner, code);
        LocalDateTime at = future();
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.Propose(
                code, "Chăm sóc", at.toString(), "NORMAL", 30));
        JsonNode clinical = json.readTree(draft(owner, conversation,
                "Kê đơn thuốc cho " + code + " ngày " + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")), 201))
                .path("data");
        assertThat(clinical.path("kind").asText()).isEqualTo("UNSUPPORTED");
        assertThat(count("agent_action_proposals", conversation)).isZero();
        assertThat(count("agent_messages", conversation)).isEqualTo(4);
    }

    @Test
    void typedWorkDraftWithUnknownAssigneeAsksForClarification() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        UUID assignee = UUID.randomUUID();
        LocalDateTime start = future();
        LocalDateTime due = start.plusHours(1);
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "work_task.create", json.readTree(json.writeValueAsString(Map.of(
                        "title", "Kiểm tra chuồng", "assignedMembershipId", assignee.toString(),
                        "scheduledAt", start.toString(), "dueAt", due.toString(), "busyUntil", due.toString(), "priority", "NORMAL")))));
        String prompt = "Tạo việc Kiểm tra chuồng cho " + assignee + " từ "
                + start.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) + " đến "
                + due.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));

        JsonNode response = json.readTree(draft(owner, conversation, prompt, 201)).path("data");

        assertThat(response.path("kind").asText()).isEqualTo("CLARIFICATION");
        assertThat(response.path("proposal").isNull()).isTrue();
        assertThat(count("agent_action_proposals", conversation)).isZero();
        assertThat(count("agent_messages", conversation)).isEqualTo(2);
    }

    @Test
    void typedWorkDraftWithModelInventedDueTimeAsksForClarification() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        UUID assignee = UUID.randomUUID();
        LocalDateTime start = future();
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "work_task.create", json.readTree(json.writeValueAsString(Map.of(
                        "title", "Kiểm tra chuồng", "assignedMembershipId", assignee.toString(),
                        "scheduledAt", start.toString(), "dueAt", start.plusHours(1).toString(), "busyUntil", start.plusHours(1).toString(),
                        "priority", "NORMAL")))));
        String prompt = "Tạo việc Kiểm tra chuồng cho " + assignee + " lúc "
                + start.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));

        JsonNode response = json.readTree(draft(owner, conversation, prompt, 201)).path("data");

        assertThat(response.path("kind").asText()).isEqualTo("CLARIFICATION");
        assertThat(response.path("proposal").isNull()).isTrue();
        assertThat(count("agent_action_proposals", conversation)).isZero();
        assertThat(count("agent_messages", conversation)).isEqualTo(2);
    }

    @Test
    void ownerWorkDraftPreviewConfirmExecuteOnce() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        UUID assignee = jdbc.queryForObject(
                "SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?", UUID.class,
                owner.farmId(), owner.userId());
        LocalDateTime start = future();
        LocalDateTime due = start.plusHours(1);
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "work_task.create", json.readTree(json.writeValueAsString(Map.of(
                        "title", "Kiểm tra chuồng", "assignedMembershipId", assignee.toString(),
                        "scheduledAt", start.toString(), "dueAt", due.toString(), "busyUntil", due.toString(), "priority", "NORMAL")))));
        String prompt = "Tạo việc Kiểm tra chuồng cho " + assignee + " từ "
                + start.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) + " đến "
                + due.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));

        JsonNode draft = json.readTree(draft(owner, conversation, prompt, 201)).path("data");
        assertThat(draft.path("kind").asText()).isEqualTo("PROPOSAL");
        assertThat(draft.at("/proposal/toolName").asText()).isEqualTo("work_task.create");
        assertThat(draft.at("/proposal/proposedChanges/assignedMembershipId").asText())
                .isEqualTo(assignee.toString());
        UUID proposalId = UUID.fromString(draft.at("/proposal/proposalId").asText());
        assertThat(workCount(owner.farmId())).isZero();

        JsonNode confirmed = action(owner, proposalId, "confirm");
        assertThat(confirmed.at("/data/confirmationStatus").asText())
                .isEqualTo("CONFIRMED_PENDING_EXECUTION");
        assertThat(workCount(owner.farmId())).isZero();

        JsonNode executed = action(owner, proposalId, "execute");
        UUID taskId = UUID.fromString(executed.at("/data/executionResult/resourceId").asText());
        assertThat(executed.at("/data/executionResult/resourceType").asText()).isEqualTo("WORK_TASK");
        assertThat(workCount(owner.farmId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT assigned_membership_id FROM work_tasks WHERE id=?",
                UUID.class, taskId)).isEqualTo(assignee);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=? "
                + "AND related_resource_type='WORK_TASK' AND related_resource_id=?",
                Integer.class, owner.farmId(), taskId)).isEqualTo(1);
        assertThat(action(owner, proposalId, "execute").at("/data/executionResult/resourceId").asText())
                .isEqualTo(taskId.toString());
        assertThat(workCount(owner.farmId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events "
                + "WHERE proposal_id=? AND event_type='EXEC_OK'", Integer.class, proposalId)).isEqualTo(1);
    }

    @Test
    void ownerFeedingDraftPreviewConfirmExecuteOnce() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        UUID barn = UUID.randomUUID();
        UUID feed = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,10,'ACTIVE')",
                barn, owner.farmId(), "North barn");
        jdbc.update("INSERT INTO feed_types(id,farm_id,name,unit,kg_per_unit,reference_price,status) "
                        + "VALUES (?,?,'Hay','kg',1,0,'ACTIVE')", feed, owner.farmId());
        LocalDateTime at = future();
        String date = at.toLocalDate().toString();
        String time = at.toLocalTime().toString();
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "feeding_schedule.create", json.readTree(json.writeValueAsString(Map.of(
                        "barnId", barn.toString(), "feedTypeId", feed.toString(),
                        "plannedQuantity", 5.5, "scheduledTime", time, "startDate", date,
                        "endDate", date, "frequency", "ONCE", "durationMinutes", 30)))));
        String prompt = "Lập lịch cho ăn chuồng " + barn + " loại thức ăn " + feed
                + " lượng 5.5 vào " + date + " " + time + " một lần trong 30 phút";

        JsonNode preview = json.readTree(draft(owner, conversation, prompt, 201)).path("data");
        assertThat(preview.path("kind").asText()).isEqualTo("PROPOSAL");
        assertThat(preview.at("/proposal/toolName").asText()).isEqualTo("feeding_schedule.create");
        UUID proposalId = UUID.fromString(preview.at("/proposal/proposalId").asText());
        assertThat(feedingCount(owner.farmId())).isZero();
        action(owner, proposalId, "confirm");
        assertThat(feedingCount(owner.farmId())).isZero();

        JsonNode result = action(owner, proposalId, "execute");
        UUID scheduleId = UUID.fromString(result.at("/data/executionResult/resourceId").asText());
        assertThat(result.at("/data/executionResult/resourceType").asText()).isEqualTo("FEEDING_SCHEDULE");
        assertThat(feedingCount(owner.farmId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT feed_type_id FROM feeding_schedules WHERE id=?",
                UUID.class, scheduleId)).isEqualTo(feed);
        assertThat(action(owner, proposalId, "execute").at("/data/executionResult/resourceId").asText())
                .isEqualTo(scheduleId.toString());
        assertThat(feedingCount(owner.farmId())).isEqualTo(1);
    }

    @Test
    void feedingBatchTargetUsesForwardCompatibleTargetKind() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        UUID batch = UUID.randomUUID();
        UUID feed = UUID.randomUUID();
        jdbc.update("INSERT INTO production_batches(id,farm_id,name,start_date,status) "
                        + "VALUES (?,?,'Batch','2026-01-01','ACTIVE')", batch, owner.farmId());
        jdbc.update("INSERT INTO feed_types(id,farm_id,name,unit,kg_per_unit,reference_price,status) "
                        + "VALUES (?,?,'Hay','kg',1,0,'ACTIVE')", feed, owner.farmId());
        LocalDateTime at = future();
        String date = at.toLocalDate().toString();
        String time = at.toLocalTime().toString();
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "feeding_schedule.create", json.readTree(json.writeValueAsString(Map.of(
                        "productionBatchId", batch.toString(), "feedTypeId", feed.toString(),
                        "plannedQuantity", 5.5, "scheduledTime", time, "startDate", date,
                        "endDate", date, "frequency", "ONCE", "durationMinutes", 30)))));
        String prompt = "Lập lịch cho ăn lô " + batch + " loại thức ăn " + feed
                + " lượng 5.5 vào " + date + " " + time + " một lần trong 30 phút";

        JsonNode preview = json.readTree(draft(owner, conversation, prompt, 201)).path("data");
        assertThat(preview.at("/proposal/targetResource/kind").asText()).isEqualTo("PRODUCTION_BATCH");
        assertThat(preview.at("/proposal/targetResource/id").asText()).isEqualTo(batch.toString());
        UUID proposalId = UUID.fromString(preview.at("/proposal/proposalId").asText());
        action(owner, proposalId, "confirm");
        UUID scheduleId = UUID.fromString(action(owner, proposalId, "execute")
                .at("/data/executionResult/resourceId").asText());
        assertThat(jdbc.queryForObject("SELECT production_batch_id FROM feeding_schedules WHERE id=?",
                UUID.class, scheduleId)).isEqualTo(batch);
    }

    @Test
    void inactiveFeedTypeAfterConfirmCannotExecute() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        UUID barn = UUID.randomUUID();
        UUID feed = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,10,'ACTIVE')",
                barn, owner.farmId(), "North barn");
        jdbc.update("INSERT INTO feed_types(id,farm_id,name,unit,kg_per_unit,reference_price,status) "
                        + "VALUES (?,?,'Hay','kg',1,0,'ACTIVE')", feed, owner.farmId());
        LocalDateTime at = future();
        String date = at.toLocalDate().toString();
        String time = at.toLocalTime().toString();
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "feeding_schedule.create", json.readTree(json.writeValueAsString(Map.of(
                        "barnId", barn.toString(), "feedTypeId", feed.toString(),
                        "plannedQuantity", 5.5, "scheduledTime", time, "startDate", date,
                        "endDate", date, "frequency", "ONCE", "durationMinutes", 30)))));
        String prompt = "Lập lịch cho ăn chuồng " + barn + " loại thức ăn " + feed
                + " lượng 5.5 vào " + date + " " + time + " một lần trong 30 phút";
        UUID proposalId = UUID.fromString(json.readTree(draft(owner, conversation, prompt, 201))
                .at("/data/proposal/proposalId").asText());
        action(owner, proposalId, "confirm");
        jdbc.update("UPDATE feed_types SET status='INACTIVE' WHERE id=?", feed);

        mvc.perform(post("/agent/action-proposals/{id}/execute", proposalId)
                        .with(request -> { request.setRemoteAddr("198.51.100." + IP.incrementAndGet()); return request; })
                        .header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId()))
                .andExpect(status().isConflict());
        assertThat(feedingCount(owner.farmId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events "
                + "WHERE proposal_id=? AND event_type='EXEC_OK'", Integer.class, proposalId)).isZero();
    }

    @Test
    void ownerVaccinationDraftPreviewConfirmExecuteOnceForExplicitCattle() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        UUID first = cattle(owner, "VAX-" + UUID.randomUUID());
        UUID second = cattle(owner, "VAX-" + UUID.randomUUID());
        String date = future().toLocalDate().toString();
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "vaccination_schedule.create", json.readTree(json.writeValueAsString(Map.of(
                        "targetScope", "CATTLE", "cattleIds", new UUID[]{first, second},
                        "vaccineName", "VaxA", "preventedDisease", "LSD",
                        "plannedDosage", "2 ml", "scheduledDate", date, "scheduledTime", "08:30", "durationMinutes", 30)))));
        String prompt = "Lập lịch tiêm phòng LSD bằng VaxA liều 2 ml cho bò " + first
                + " và " + second + " ngày " + date + " 08:30 trong 30 phút";

        JsonNode preview = json.readTree(draft(owner, conversation, prompt, 201)).path("data");
        assertThat(preview.path("kind").asText()).isEqualTo("PROPOSAL");
        assertThat(preview.at("/proposal/toolName").asText()).isEqualTo("vaccination_schedule.create");
        assertThat(preview.at("/proposal/proposedChanges/cattleIds").size()).isEqualTo(2);
        UUID proposalId = UUID.fromString(preview.at("/proposal/proposalId").asText());
        assertThat(vaccinationCount(owner.farmId())).isZero();
        action(owner, proposalId, "confirm");
        assertThat(vaccinationCount(owner.farmId())).isZero();

        JsonNode result = action(owner, proposalId, "execute");
        UUID scheduleId = UUID.fromString(result.at("/data/executionResult/resourceId").asText());
        assertThat(result.at("/data/executionResult/resourceType").asText())
                .isEqualTo("VACCINATION_SCHEDULE");
        assertThat(vaccinationCount(owner.farmId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_targets "
                + "WHERE farm_id=? AND schedule_id=? AND selected=true",
                Integer.class, owner.farmId(), scheduleId)).isEqualTo(2);
        assertThat(action(owner, proposalId, "execute").at("/data/executionResult/resourceId").asText())
                .isEqualTo(scheduleId.toString());
        assertThat(vaccinationCount(owner.farmId())).isEqualTo(1);
    }

    @Test
    void soldCattleAfterVaccinationConfirmCannotExecute() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        UUID cattleId = cattle(owner, "VAX-" + UUID.randomUUID());
        String date = future().toLocalDate().toString();
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "vaccination_schedule.create", json.readTree(json.writeValueAsString(Map.of(
                        "targetScope", "CATTLE", "cattleIds", new UUID[]{cattleId},
                        "vaccineName", "VaxA", "preventedDisease", "LSD",
                        "plannedDosage", "2 ml", "scheduledDate", date, "scheduledTime", "08:30", "durationMinutes", 30)))));
        String prompt = "Lập lịch tiêm phòng LSD bằng VaxA liều 2 ml cho bò " + cattleId
                + " ngày " + date + " 08:30 trong 30 phút";
        UUID proposalId = UUID.fromString(json.readTree(draft(owner, conversation, prompt, 201))
                .at("/data/proposal/proposalId").asText());
        action(owner, proposalId, "confirm");
        jdbc.update("UPDATE cattle SET status='SOLD' WHERE id=? AND farm_id=?", cattleId, owner.farmId());

        mvc.perform(post("/agent/action-proposals/{id}/execute", proposalId)
                        .with(request -> { request.setRemoteAddr("198.51.100." + IP.incrementAndGet()); return request; })
                        .header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId()))
                .andExpect(status().isConflict());
        assertThat(vaccinationCount(owner.farmId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events "
                + "WHERE proposal_id=? AND event_type='EXEC_OK'", Integer.class, proposalId)).isZero();
    }

    @Test
    void vaccinationWithTwentyOneCattleCreatesNoProposal() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        List<UUID> cattleIds = IntStream.range(0, 21).mapToObj(i -> UUID.randomUUID()).toList();
        String date = future().toLocalDate().toString();
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "vaccination_schedule.create", json.readTree(json.writeValueAsString(Map.of(
                        "targetScope", "CATTLE", "cattleIds", cattleIds,
                        "vaccineName", "VaxA", "preventedDisease", "LSD",
                        "plannedDosage", "2 ml", "scheduledDate", date, "scheduledTime", "08:30", "durationMinutes", 30)))));
        String prompt = "Lập lịch tiêm phòng LSD bằng VaxA liều 2 ml cho bò "
                + String.join(" và ", cattleIds.stream().map(UUID::toString).toList())
                + " ngày " + date + " 08:30 trong 30 phút";

        JsonNode response = json.readTree(draft(owner, conversation, prompt, 201)).path("data");
        assertThat(response.path("kind").asText()).isEqualTo("CLARIFICATION");
        assertThat(count("agent_action_proposals", conversation)).isZero();
        assertThat(vaccinationCount(owner.farmId())).isZero();
    }

    @Test
    void workAssigneeDisabledAfterConfirmCannotExecute() throws Exception {
        Actor owner = owner();
        Actor other = owner();
        UUID conversation = conversation(owner);
        UUID assignee = UUID.randomUUID();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) "
                        + "VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                assignee, owner.farmId(), other.userId());
        LocalDateTime start = future();
        LocalDateTime due = start.plusHours(1);
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.ProposeTyped(
                "work_task.create", json.readTree(json.writeValueAsString(Map.of(
                        "title", "Kiểm tra chuồng", "assignedMembershipId", assignee.toString(),
                        "scheduledAt", start.toString(), "dueAt", due.toString(), "busyUntil", due.toString(), "priority", "NORMAL")))));
        String prompt = "Tạo việc Kiểm tra chuồng cho " + assignee + " từ "
                + start.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) + " đến "
                + due.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        JsonNode preview = json.readTree(draft(owner, conversation, prompt, 201)).path("data");
        UUID proposalId = UUID.fromString(preview.at("/proposal/proposalId").asText());
        action(owner, proposalId, "confirm");
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE id=?", assignee);
        entityManager.clear();

        mvc.perform(post("/agent/action-proposals/{id}/execute", proposalId)
                        .with(request -> { request.setRemoteAddr("198.51.100." + IP.incrementAndGet()); return request; })
                        .header("Authorization", "Bearer " + owner.token())
                        .header("X-Farm-Id", owner.farmId()))
                .andExpect(status().isConflict());
        assertThat(workCount(owner.farmId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposal_events "
                + "WHERE proposal_id=? AND event_type='EXEC_OK'", Integer.class, proposalId)).isZero();
    }

    @Test
    void revokedOwnerAfterPlannerCallLeavesNoProposalOrMessages() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        when(planner.plan(anyString())).thenAnswer(invocation -> {
            jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?",
                    owner.farmId(), owner.userId());
            entityManager.clear();
            return new AgentActionDraftChoice.NoAction(AgentActionDraftChoice.Reason.UNSUPPORTED, null);
        });
        draft(owner, conversation, "Vệ sinh BO-01 ngày mai", 403);
        assertThat(count("agent_action_proposals", conversation)).isZero();
        assertThat(count("agent_messages", conversation)).isZero();
    }

    @Test
    void unavailablePlannerStoresOnlyGenericFailureExchange() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        when(planner.plan(anyString())).thenThrow(new AppException(ErrorCode.SERVICE_UNAVAILABLE, "SECRET MODEL PAYLOAD"));
        String response = draft(owner, conversation, "Vệ sinh BO-01 ngày mai", 503);
        assertThat(response).doesNotContain("SECRET MODEL PAYLOAD");
        assertThat(count("agent_action_proposals", conversation)).isZero();
        assertThat(count("agent_messages", conversation)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT content FROM agent_messages WHERE conversation_id=? AND role='ASSISTANT'",
                String.class, conversation)).doesNotContain("SECRET");
    }

    @Test
    void draftCannotAddTwoMessagesWhenConversationAlreadyHas99() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        for (int i = 0; i < 99; i++) {
            jdbc.update("INSERT INTO agent_messages(id,conversation_id,farm_id,role,content) "
                            + "VALUES (?,?,?,'USER','existing')", UUID.randomUUID(), conversation, owner.farmId());
        }
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.NoAction(
                AgentActionDraftChoice.Reason.UNSUPPORTED, null));
        draft(owner, conversation, "Vệ sinh BO-01 ngày mai", 409);
        assertThat(count("agent_messages", conversation)).isEqualTo(99);
        assertThat(count("agent_action_proposals", conversation)).isZero();
        jdbc.update("INSERT INTO agent_messages(id,conversation_id,farm_id,role,content) "
                        + "VALUES (?,?,?,'USER','existing')", UUID.randomUUID(), conversation, owner.farmId());
        draft(owner, conversation, "Vệ sinh BO-01 ngày mai", 409);
        assertThat(count("agent_messages", conversation)).isEqualTo(100);
    }

    @Test
    void foreignConversationRemainsHiddenAfterWorkerJoinsFarm() throws Exception {
        Actor owner = owner();
        Actor other = owner();
        UUID conversation = conversation(owner);
        when(planner.plan(anyString())).thenReturn(new AgentActionDraftChoice.NoAction(
                AgentActionDraftChoice.Reason.UNSUPPORTED, null));
        draft(other, owner.farmId(), conversation, "Vệ sinh BO-01 ngày mai", 403);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) "
                        + "VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), owner.farmId(), other.userId());
        entityManager.clear();
        draft(other, owner.farmId(), conversation, "Vệ sinh BO-01 ngày mai", 404);
        draft(other, other.farmId(), conversation, "Vệ sinh BO-01 ngày mai", 404);
        assertThat(count("agent_messages", conversation)).isZero();
        assertThat(count("agent_action_proposals", conversation)).isZero();
    }

    @Test
    void draftRejectsMalformedAndUnexpectedRequestFields() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner);
        String[] invalidBodies = {
                "{}", "{\"content\":\"\"}", "{\"content\":null}",
                "{\"content\":25}", "{\"content\":\"x\",\"farmId\":\"forged\"}",
                json.writeValueAsString(Map.of("content", "x".repeat(2001))),
                json.writeValueAsString(Map.of("content", "Vệ sinh\0chuồng"))
        };
        for (String body : invalidBodies) {
            mvc.perform(post("/agent/conversations/{id}/action-drafts", conversation)
                        .header("Idempotency-Key", AgentRetryTestFixtures.key())
                            .with(request -> { request.setRemoteAddr("198.51.100." + IP.incrementAndGet()); return request; })
                            .header("Authorization", "Bearer " + owner.token())
                            .header("X-Farm-Id", owner.farmId())
                            .contentType("application/json").content(body))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(post("/agent/conversations/{id}/action-drafts", conversation)
                        .header("Idempotency-Key", AgentRetryTestFixtures.key())
                        .with(request -> { request.setRemoteAddr("198.51.100." + IP.incrementAndGet()); return request; })
                        .header("Authorization", "Bearer " + owner.token())
                        .contentType("application/json").content("{\"content\":\"Vệ sinh BO-01\"}"))
                .andExpect(status().isBadRequest());
        assertThat(count("agent_messages", conversation)).isZero();
        assertThat(count("agent_action_proposals", conversation)).isZero();
    }

    private String draft(Actor actor, UUID conversation, String content, int expectedStatus) throws Exception {
        return draft(actor, actor.farmId(), conversation, content, expectedStatus);
    }

    private String draft(Actor actor, UUID selectedFarm, UUID conversation,
                         String content, int expectedStatus) throws Exception {
        return mvc.perform(post("/agent/conversations/{id}/action-drafts", conversation)
                        .header("Idempotency-Key", AgentRetryTestFixtures.key())
                        .with(request -> { request.setRemoteAddr("198.51.100." + IP.incrementAndGet()); return request; })
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", selectedFarm)
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("content", content))))
                .andExpect(status().is(expectedStatus)).andReturn().getResponse().getContentAsString();
    }

    private int count(String table, UUID conversation) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE conversation_id=?",
                Integer.class, conversation);
    }

    private int workCount(UUID farmId) {
        return jdbc.queryForObject("SELECT count(*) FROM work_tasks WHERE farm_id=?",
                Integer.class, farmId);
    }

    private int feedingCount(UUID farmId) {
        return jdbc.queryForObject("SELECT count(*) FROM feeding_schedules WHERE farm_id=?",
                Integer.class, farmId);
    }

    private int vaccinationCount(UUID farmId) {
        return jdbc.queryForObject("SELECT count(*) FROM vaccination_schedules WHERE farm_id=?",
                Integer.class, farmId);
    }

    private JsonNode action(Actor actor, UUID proposalId, String operation) throws Exception {
        String body = mvc.perform(post("/agent/action-proposals/{id}/{operation}", proposalId, operation)
                        .with(request -> { request.setRemoteAddr("198.51.100." + IP.incrementAndGet()); return request; })
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(body);
    }

    private String prompt(String code, LocalDateTime at) {
        return "Vệ sinh chuồng cho " + code + " ngày " + at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) + " trong 30 phút";
    }

    private LocalDateTime future() {
        return LocalDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(2).withSecond(0).withNano(0);
    }

    private Actor owner() throws Exception {
        String name = "draft_" + UUID.randomUUID().toString().replace("-", "");
        String response = mvc.perform(post("/test/farms")
                        .with(request -> { request.setRemoteAddr(name); return request; })
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("username", name, "email", name + "@example.test",
                                "password", "StrongPass!123", "farmName", name))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        JsonNode data = json.readTree(response).path("data");
        return new Actor(data.path("token").asText(),
                UUID.fromString(data.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(data.at("/user/id").asText()));
    }

    private UUID conversation(Actor actor) throws Exception {
        String response = mvc.perform(post("/agent/conversations")
                        .with(request -> { request.setRemoteAddr(UUID.randomUUID().toString()); return request; })
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(response).at("/data/id").asText());
    }

    private UUID cattle(Actor actor, String code) throws Exception {
        String response = mvc.perform(post("/cattle")
                        .header("Authorization", "Bearer " + actor.token())
                        .header("X-Farm-Id", actor.farmId())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("code", code, "breed", "Brahman",
                                "sex", "MALE", "birthDate", "2024-01-01", "source", "Purchased",
                                "entryDate", "2026-01-01", "purchasePrice", 1000,
                                "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(response).at("/data/id").asText());
    }
}
