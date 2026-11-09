package com.smartcattle.core_service.integration.operations.acceptance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * One task taxonomy for owner portal and field app (types, the evidence each needs and how it is reviewed), and a
 * lot's care plan handed out day by day: today's work of every lot, suggested to the barn's people, assigned as
 * work tasks that carry their evidence list, and the evidence a worker turns in.
 */
@SpringBootTest(properties = {"spring.flyway.default-schema=task_acceptance_verify",
        "spring.jpa.properties.hibernate.default_schema=task_acceptance_verify", "spring.datasource.hikari.schema=task_acceptance_verify"})
@AutoConfigureMockMvc
class TaskAcceptanceIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired OperationsClock clock;
    record Actor(String token, UUID farm, UUID user, UUID member) { }
    final List<Actor> actors = new ArrayList<>();

    @AfterEach
    void cleanup() {
        assertThat(jdbc.queryForObject("select current_schema()", String.class)).isEqualTo("task_acceptance_verify");
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            for (Actor a : actors) {
                jdbc.update("update work_tasks set time_slot_id=null,execution_round_id=null,planned_starts_at=null,planned_ends_at=null,timing_state='UNSCHEDULED' where farm_id=?", a.farm());
                for (String t : List.of("vaccine_deferrals", "work_task_targets", "work_task_review_events", "work_task_specs", "work_time_slots", "work_time_plan_history", "work_time_plans",
                        "work_execution_rounds", "sync_change_logs", "sync_farm_counters", "notifications", "operations_audit_logs",
                        "work_tasks", "production_batch_care_plans", "care_templates", "farm_worker_barns", "feed_completeness_confirmations",
                        "batch_feed_revisions", "cattle_batch_memberships", "expense_records", "vaccination_records", "vaccination_targets",
                        "vaccination_schedules", "treatment_records", "health_case_events", "health_cases", "health_records", "care_records", "care_schedules", "daily_feed_logs",
                        "feeding_schedules", "cattle_command_receipts", "cattle_audit_logs", "growth_records", "cattle_movement_records",
                        "cattle_intake_records", "cattle", "barns", "production_batches", "farm_subscriptions"))
                    if (Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass(?) is not null", Boolean.class, "task_acceptance_verify." + t)))
                        jdbc.update("delete from " + t + " where farm_id=?", a.farm());
            }
            for (Actor a : actors) jdbc.update("delete from notification_preferences where farm_membership_id=?", a.member());
            for (Actor a : actors) jdbc.update("delete from farm_memberships where farm_id=?", a.farm());
            for (Actor a : actors) jdbc.update("delete from farms where id=?", a.farm());
            for (Actor a : actors) jdbc.update("delete from users where id=?", a.user());
        });
    }

    @Test
    void theTaxonomyAnswersInTheLanguageTheClientAsksFor() throws Exception {
        Actor a = owner();
        JsonNode vi = read(a, "/task-types");
        assertThat(type(vi, "feed").path("name").asText()).isEqualTo("Cho ăn");
        JsonNode en = call(as(get("/task-types").header("Accept-Language", "en-US,en;q=0.9,vi;q=0.5"), a), null, 200);
        assertThat(en.path("groups").findValuesAsText("name")).doesNotContain("Chăm sóc").contains("Care");
        JsonNode feed = type(en, "feed");
        assertThat(feed.path("name").asText()).isEqualTo("Feeding");
        assertThat(feed.path("target").asText()).isEqualTo("Barn");
        assertThat(feed.path("evidence").findValuesAsText("label")).hasSize(5).doesNotContain("Số bao đã đổ");
        assertThat(en.path("types").findValuesAsText("key")).isEqualTo(vi.path("types").findValuesAsText("key"));
        JsonNode th = call(as(get("/task-types").header("Accept-Language", "th-TH"), a), null, 200);
        assertThat(type(th, "feed").path("name").asText()).as("unshipped languages get the source").isEqualTo("Cho ăn");
    }

    @Test
    void theTaxonomyIsOneListForEveryClient() throws Exception {
        Actor a = owner();
        JsonNode tax = read(a, "/task-types");
        assertThat(tax.path("groups")).hasSize(6);
        assertThat(tax.path("types")).hasSize(23);
        JsonNode feed = type(tax, "feed");
        assertThat(feed.path("group").asText()).isEqualTo("care");
        assertThat(feed.path("reviewLevel").asText()).isEqualTo("auto");
        assertThat(feed.path("evidence").findValuesAsText("kind")).containsExactly("num", "cam", "num", "cam", "cam");
        JsonNode temp = type(tax, "temp");
        assertThat(temp.at("/evidence/1/optional").asBoolean()).isTrue();
        assertThat(type(tax, "vacc").path("reviewLevel").asText()).isEqualTo("verify");
    }

    @Test
    void todaysWorkComesFromEachLotsPlanAndIsSuggestedToItsBarnsPeople() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), lan = worker(a);
        UUID lot = lotWithPlan(a, today().minusDays(1));
        UUID barn = barnWithCattle(a, lot, 5);
        for (Actor w : List.of(mai, lan)) jdbc.update("insert into farm_worker_barns(farm_id,membership_id,barn_id) values (?,?,?)", a.farm(), w.member(), barn);

        JsonNode day = read(a, "/care-plans/day?date=" + today());
        JsonNode items = day.path("items");
        // Day 2 of the plan: two feeds, a temperature check; the day-1 vaccine is not on it.
        assertThat(items).hasSize(3);
        JsonNode first = items.get(0);
        assertThat(first.path("day").asInt()).isEqualTo(2);
        assertThat(first.path("time").asText()).startsWith("06:00");
        assertThat(first.path("taskType").asText()).isEqualTo("feed");
        assertThat(first.path("heads").asInt()).isEqualTo(5);
        assertThat(first.path("evidence").findValuesAsText("kind")).containsExactly("num", "cam", "num", "cam", "cam");
        assertThat(type(items, "temp").path("taskType").asText()).isEqualTo("temp");
        // Barn work is split by minutes between the barn's people.
        var suggested = StreamSupport.stream(items.spliterator(), false).map(i -> i.path("suggestedMembershipId").asText()).distinct().toList();
        assertThat(suggested).containsExactlyInAnyOrder(mai.member().toString(), lan.member().toString());
        assertThat(read(mai, "/care-plans/day?date=" + today()).path("items")).hasSize(3);
    }

    @Test
    void aPersonBusyAtThatTimeIsNotSuggestedEvenWithFewerMinutes() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), lan = worker(a);
        UUID lot = lotWithPlan(a, today().minusDays(1));
        UUID barn = barnWithCattle(a, lot, 5);
        for (Actor w : List.of(mai, lan)) jdbc.update("insert into farm_worker_barns(farm_id,membership_id,barn_id) values (?,?,?)", a.farm(), w.member(), barn);
        // Mai has 30 minutes, at 06:00; Lan has an hour, at 10:00. The 06:00 feed goes to Lan, who is free then.
        standalone(a, mai, "06:00", "06:30");
        standalone(a, lan, "10:00", "11:00");

        JsonNode feed = read(a, "/care-plans/day?date=" + today()).path("items").get(0);
        assertThat(feed.path("time").asText()).startsWith("06:00");
        assertThat(feed.path("suggestedMembershipId").asText()).isEqualTo(lan.member().toString());
        var assign = Map.of("productionBatchId", lot, "date", today().toString(), "slot", feed.path("slot").asText(), "membershipId", mai.member());
        var refused = json.readTree(mvc.perform(write(post("/care-plans/day/assign"), a).contentType("application/json")
                .content(json.writeValueAsString(assign))).andExpect(status().isConflict()).andReturn().getResponse().getContentAsString());
        assertThat(refused.path("code").asText()).isEqualTo("WORK_TASK_TIME_CONFLICT");
    }

    void standalone(Actor a, Actor who, String from, String to) throws Exception {
        call(write(post("/work-tasks"), a), Map.of("title", "Việc khác", "scheduledAt", today() + "T" + from + ":00",
                "dueAt", today() + "T" + to + ":00", "busyUntil", today() + "T" + to + ":00", "priority", "NORMAL",
                "assignedMembershipId", who.member()), 201);
    }

    @Test
    void assigningAPlanItemMakesOneWorkTaskCarryingItsEvidence() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID lot = lotWithPlan(a, today().minusDays(1));
        barnWithCattle(a, lot, 4);
        JsonNode item = read(a, "/care-plans/day?date=" + today()).path("items").get(0);
        var assign = new HashMap<String, Object>(Map.of("productionBatchId", lot, "date", today().toString(),
                "slot", item.path("slot").asText(), "membershipId", mai.member()));

        JsonNode assigned = call(write(post("/care-plans/day/assign"), a), assign, 200);
        String task = assigned.path("workTaskId").asText();
        assertThat(assigned.path("assignedMembershipId").asText()).isEqualTo(mai.member().toString());
        assertThat(assigned.path("status").asText()).isEqualTo("PLANNED");
        JsonNode work = read(mai, "/work-tasks/" + task);
        assertThat(work.path("title").asText()).isEqualTo("Cho ăn · khẩu phần A");
        assertThat(work.path("scheduledAt").asText()).isEqualTo(today() + "T06:00:00");
        // The same plan item cannot be handed out twice.
        call(write(post("/care-plans/day/assign"), a), assign, 409);
        call(write(post("/care-plans/day/assign"), mai), assign, 403);

        JsonNode spec = read(mai, "/work-task-specs?taskIds=" + task).get(0);
        assertThat(spec.path("taskType").asText()).isEqualTo("feed");
        assertThat(spec.path("evidence").findValuesAsText("kind")).containsExactly("num", "cam", "num", "cam", "cam");
        // Its plan day: left undone, it is missed on that day, not moved to another.
        assertThat(spec.path("planDate").asText()).isEqualTo(today().toString());
        assertThat(read(a, "/care-plans/day?date=" + today()).path("items").get(0).path("workTaskId").asText()).isEqualTo(task);
        String own = taskFor(a, mai, "repair");
        assertThat(read(a, "/work-task-specs?taskIds=" + own).get(0).path("planDate").isNull()).isTrue();
    }

    @Test
    void aTemplateTaskCarriesTheEvidenceAndReviewTheOwnerSetToTheWorkTask() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        var feed = new HashMap<String, Object>(task("FEED", "Cho ăn · khẩu phần A", "06:00", 30, 1, 40));
        feed.put("type", "feed");
        feed.put("reviewLevel", "light");
        feed.put("evidence", List.of(Map.of("kind", "kg", "label", "Số kg thực tế", "optional", false),
                Map.of("kind", "cam", "label", "Ảnh thùng nước", "optional", true)));
        String template = call(write(post("/care-templates"), a), Map.of("name", "Riêng", "lengthDays", 40,
                "phases", List.of(Map.of("name", "Cả kỳ", "fromDay", 1, "toDay", 40)), "tasks", List.of(feed)), 201).path("id").asText();
        String lot = call(write(post("/production-batches"), a), Map.of("name", "Lô T11", "startDate", today().toString()), 201).path("id").asText();
        call(write(put("/production-batches/" + lot + "/care-plan"), a), Map.of("templateId", template, "startDate", today().toString()), 200);

        JsonNode item = read(a, "/care-plans/day?date=" + today()).path("items").get(0);
        assertThat(item.path("reviewLevel").asText()).isEqualTo("light");
        assertThat(item.path("evidence").findValuesAsText("label")).containsExactly("Số kg thực tế", "Ảnh thùng nước");
        String task = call(write(post("/care-plans/day/assign"), a), Map.of("productionBatchId", lot, "date", today().toString(),
                "slot", item.path("slot").asText(), "membershipId", mai.member()), 200).path("workTaskId").asText();
        JsonNode spec = read(mai, "/work-task-specs?taskIds=" + task).get(0);
        assertThat(spec.path("reviewLevel").asText()).isEqualTo("light");
        assertThat(spec.at("/evidence/1/optional").asBoolean()).isTrue();
        assertThat(spec.path("requiredTotal").asInt()).isEqualTo(1);

        var bad = new HashMap<String, Object>(feed);
        bad.put("evidence", List.of(Map.of("kind", "smell", "label", "Mùi", "optional", false)));
        call(write(post("/care-templates"), a), Map.of("name", "Sai", "lengthDays", 40,
                "phases", List.of(Map.of("name", "Cả kỳ", "fromDay", 1, "toDay", 40)), "tasks", List.of(bad)), 400);
    }

    @Test
    void theWorkerTurnsInValuesOfTheRightKind() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), other = worker(a);
        UUID lot = lotWithPlan(a, today().minusDays(1));
        barnWithCattle(a, lot, 4);
        JsonNode item = read(a, "/care-plans/day?date=" + today()).path("items").get(0);
        String task = call(write(post("/care-plans/day/assign"), a), Map.of("productionBatchId", lot, "date", today().toString(),
                "slot", item.path("slot").asText(), "membershipId", mai.member()), 200).path("workTaskId").asText();

        call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 0, "value", "nhiều"))), 400);
        call(write(post("/work-tasks/" + task + "/evidence"), other), Map.of("items", List.of(Map.of("index", 0, "value", 16.5))), 404);
        JsonNode spec = call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 0, "value", 16.5))), 200);
        assertThat(spec.at("/submitted/0/value").asDouble()).isEqualTo(16.5);
        assertThat(spec.path("submittedBy").asText()).isEqualTo(mai.user().toString());
        assertThat(spec.path("requiredDone").asInt()).isEqualTo(1);
        assertThat(spec.path("requiredTotal").asInt()).isEqualTo(4);
    }

    @Test
    void theOwnerSetsTheTypeOfAnyTask() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        String task = call(write(post("/work-tasks"), a), Map.of("title", "Sửa máy bơm", "scheduledAt", "2090-01-02T08:00:00",
                "dueAt", "2090-01-02T09:00:00", "priority", "NORMAL", "assignedMembershipId", mai.member(), "busyUntil", "2090-01-02T09:00:00"), 201)
                .path("id").asText();
        JsonNode spec = call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", "repair"), 200);
        assertThat(spec.path("reviewLevel").asText()).isEqualTo("light");
        assertThat(spec.path("evidence").findValuesAsText("kind")).containsExactly("cam", "ok");
        call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", "nope"), 400);
        call(write(put("/work-tasks/" + task + "/spec"), mai), Map.of("taskType", "repair"), 403);
    }

    @Test
    void aHandedInTaskWaitsForTheOwnerUntilAcceptedOrReturned() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        String task = taskFor(a, mai, "stockcount");
        start(mai, task);

        // The required count is missing: nothing is handed in.
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 400);
        call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 0, "value", 38))), 200);
        JsonNode in = call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 200);
        assertThat(in.at("/review/state").asText()).isEqualTo("SUBMITTED");
        assertThat(in.at("/review/handedInAt").isNull()).isFalse();
        assertThat(read(a, "/work-tasks/" + task).path("status").asText()).isEqualTo("IN_PROGRESS");
        // Handed in is locked; the worker cannot finish it alone.
        call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 0, "value", 38))), 409);
        call(write(post("/work-tasks/" + task + "/complete"), mai), Map.of("expectedVersion", version(mai, task), "result", "Xong"), 409);
        assertThat(jdbc.queryForObject("select count(*) from notifications where recipient_user_id=? and related_resource_id=? and title like '%nộp%'",
                Integer.class, a.user(), UUID.fromString(task))).isEqualTo(1);
        assertThat(read(a, "/work-task-reviews?state=SUBMITTED").findValuesAsText("workTaskId")).contains(task);
        call(as(get("/work-task-reviews?state=SUBMITTED"), mai), null, 403);

        // Returned with a reason, the worker adds what was missing and hands it in again.
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "RETURN"), 400);
        call(write(post("/work-tasks/" + task + "/review"), mai), Map.of("decision", "ACCEPT"), 403);
        JsonNode back = call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "RETURN", "note", "Chụp lại ảnh sau"), 200);
        assertThat(back.at("/review/state").asText()).isEqualTo("RETURNED");
        assertThat(back.at("/review/decisionNote").asText()).isEqualTo("Chụp lại ảnh sau");
        assertThat(jdbc.queryForObject("select count(*) from notifications where recipient_user_id=? and related_resource_id=?",
                Integer.class, mai.user(), UUID.fromString(task))).isGreaterThanOrEqualTo(1);
        call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 0, "value", 38))), 200);
        String handedIn = call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 200).at("/review/handedInAt").asText();

        JsonNode done = call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        assertThat(done.at("/review/state").asText()).isEqualTo("ACCEPTED");
        JsonNode work = read(a, "/work-tasks/" + task);
        assertThat(work.path("status").asText()).isEqualTo("COMPLETED");
        // Done when it was handed in, not when the owner looked.
        assertThat(work.path("completedAt").asText()).isEqualTo(handedIn);
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 409);
        assertThat(jdbc.queryForObject("select count(*) from work_task_review_events where work_task_id=?", Integer.class, UUID.fromString(task)))
                .isEqualTo(4);
    }

    @Test
    void anAutoReviewedTaskCompletesWhenHandedIn() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        String task = taskFor(a, mai, "water");
        start(mai, task);
        call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 0, "value", true))), 200);
        JsonNode in = call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 200);
        assertThat(in.at("/review/state").asText()).isEqualTo("ACCEPTED");
        assertThat(read(a, "/work-tasks/" + task).path("status").asText()).isEqualTo("COMPLETED");
        // A second press changes nothing.
        assertThat(call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 200).at("/review/state").asText()).isEqualTo("ACCEPTED");
    }

    @Test
    void acceptingAnywayNeedsAReason() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        String task = taskFor(a, mai, "stockcount");
        start(mai, task);
        call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 0, "value", 38))), 200);
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 200);
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT_ANYWAY"), 400);
        JsonNode ok = call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT_ANYWAY", "note", "Ảnh mờ nhưng đã kiểm tra tại chỗ"), 200);
        assertThat(ok.at("/review/decision").asText()).isEqualTo("ACCEPT_ANYWAY");
        assertThat(read(a, "/work-tasks/" + task).path("status").asText()).isEqualTo("COMPLETED");
    }

    @Test
    void theAssigneeReportsWhyTheWorkCannotBeDone() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), other = worker(a);
        String task = taskFor(a, mai, "stockcount");
        call(write(post("/work-tasks/" + task + "/blocked"), mai), Map.of("reason", "SMELL"), 400);
        call(write(post("/work-tasks/" + task + "/blocked"), other), Map.of("reason", "MISSING_SUPPLY"), 404);
        JsonNode spec = call(write(post("/work-tasks/" + task + "/blocked"), mai),
                Map.of("reason", "MISSING_SUPPLY", "note", "Hết gioăng trong kho"), 200);
        assertThat(spec.at("/review/blockedReason").asText()).isEqualTo("MISSING_SUPPLY");
        assertThat(spec.at("/review/blockedNote").asText()).isEqualTo("Hết gioăng trong kho");
        assertThat(jdbc.queryForObject("select count(*) from notifications where recipient_user_id=? and related_resource_id=? and title like '%không làm được%'",
                Integer.class, a.user(), UUID.fromString(task))).isEqualTo(1);
        // The owner sorted it out; the worker does the work and hands it in, which clears the report.
        start(mai, task);
        call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 0, "value", 38))), 200);
        JsonNode in = call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 200);
        assertThat(in.at("/review/blockedReason").isNull()).isTrue();
    }

    @Test
    void workWaitingForTheOwnerIsDecidedBeforeItIsCancelledOrGivenToSomeoneElse() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), tu = worker(a);
        String task = taskFor(a, mai, "stockcount");
        start(mai, task);
        call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 0, "value", 38))), 200);
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 200);

        // Handed in: cancelling or handing it to Tú would leave it in the review queue for good.
        call(write(post("/work-tasks/" + task + "/cancel"), a), Map.of("expectedVersion", version(a, task), "reason", "Đổi kế hoạch"), 409);
        call(write(patch("/work-tasks/" + task), a), Map.of("expectedVersion", version(a, task), "assignedMembershipId", tu.member()), 409);

        // Returned, it may go to Tú, who starts it afresh.
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "RETURN", "note", "Đếm lại"), 200);
        JsonNode given = call(write(patch("/work-tasks/" + task), a), Map.of("expectedVersion", version(a, task),
                "assignedMembershipId", tu.member()), 200);
        assertThat(given.path("status").asText()).isEqualTo("PLANNED");
        assertThat(given.path("assignedMembershipId").asText()).isEqualTo(tu.member().toString());
    }

    @Test
    void aWorkerWhoLeavesHandsOverOpenWorkButNotWorkWaitingForReview() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), tu = worker(a);
        String handedIn = taskFor(a, mai, "stockcount"), open = taskAt(a, mai, "stockcount", clock.now().plusMinutes(90));
        start(mai, handedIn);
        call(write(post("/work-tasks/" + handedIn + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 0, "value", 38))), 200);
        call(write(post("/work-tasks/" + handedIn + "/hand-in"), mai), null, 200);

        long v = jdbc.queryForObject("select version from farm_memberships where id=?", Long.class, mai.member());
        call(write(post("/farms/" + a.farm() + "/workers/" + mai.member() + "/offboard"), a), Map.of("leftOn", today().toString(),
                "reason", "RESIGNED", "handoverMembershipId", tu.member(), "expectedVersion", v), 200);
        assertThat(read(a, "/work-tasks/" + open).path("assignedMembershipId").asText()).isEqualTo(tu.member().toString());
        // Mai's counted work is still the owner's to decide, as she handed it in.
        assertThat(read(a, "/work-tasks/" + handedIn).path("assignedMembershipId").asText()).isEqualTo(mai.member().toString());
        call(write(post("/work-tasks/" + handedIn + "/review"), a), Map.of("decision", "ACCEPT"), 200);
    }

    @Test
    void handingTheWorkToSomeoneElseClearsTheReportThatItCouldNotBeDone() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), tu = worker(a);
        String task = taskFor(a, mai, "stockcount");
        call(write(post("/work-tasks/" + task + "/blocked"), mai), Map.of("reason", "EQUIPMENT", "note", "Cân hỏng"), 200);
        call(write(patch("/work-tasks/" + task), a), Map.of("expectedVersion", version(a, task), "assignedMembershipId", tu.member()), 200);
        assertThat(read(a, "/work-task-specs?taskIds=" + task).get(0).at("/review/blockedReason").isNull()).isTrue();
    }

    @Test
    void aWorkerStartsAReviewedTaskFromHalfAnHourBeforeItsTime() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        start(mai, taskAt(a, mai, "stockcount", clock.now().plusMinutes(20)));
        String later = taskAt(a, mai, "stockcount", clock.now().plusMinutes(90));
        call(write(post("/work-tasks/" + later + "/start"), mai), Map.of("expectedVersion", version(mai, later)), 409);
        // The owner may start it whenever they like.
        start(a, later);
    }

    String repairFor(Actor a, Actor who) throws Exception { return taskFor(a, who, "repair"); }

    /** A task the worker can start now: it is due to begin in a few minutes. */
    String taskFor(Actor a, Actor who, String type) throws Exception { return taskAt(a, who, type, clock.now().plusMinutes(5)); }

    static final DateTimeFormatter LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    String taskAt(Actor a, Actor who, String type, LocalDateTime at) throws Exception {
        String from = at.format(LOCAL), to = at.plusHours(1).format(LOCAL);
        String task = call(write(post("/work-tasks"), a), Map.of("title", "Việc " + type, "scheduledAt", from,
                "dueAt", to, "priority", "NORMAL", "assignedMembershipId", who.member(), "busyUntil", to), 201)
                .path("id").asText();
        call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", type), 200);
        return task;
    }

    long version(Actor who, String task) throws Exception { return read(who, "/work-tasks/" + task).path("version").asLong(); }

    void start(Actor who, String task) throws Exception {
        call(write(post("/work-tasks/" + task + "/start"), who), Map.of("expectedVersion", version(who, task)), 200);
    }

    // ---------------------------------------------------------------- helpers

    LocalDate today() { return clock.now().toLocalDate(); }

    static JsonNode type(JsonNode tax, String key) {
        JsonNode list = tax.has("types") ? tax.path("types") : tax;
        for (JsonNode t : list) if (key.equals(t.path("key").asText()) || key.equals(t.path("taskType").asText())) return t;
        throw new AssertionError("no " + key);
    }

    @Test
    void aSickCowMissesTheLotsVaccineAndIsVaccinatedOnceWellAgain() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID lot = lotWithPlan(a, today());
        barnWithCattle(a, lot, 4);
        List<String> cows = jdbc.queryForList("select id::text from cattle where production_batch_id=? order by code", String.class, lot);
        String sick = cows.get(0), culled = cows.get(1);
        for (String cow : List.of(sick, culled))
            call(write(post("/health-records"), mai), Map.of("cattleId", cow, "observedAt", clock.now().minusHours(1).withNano(0).toString(),
                    "symptoms", "Bỏ ăn", "severity", "MODERATE"), 201);
        String sickCode = read(a, "/cattle/" + sick).path("code").asText();

        // Day 1 of the plan: the vaccine leaves out the two cows being handled.
        JsonNode vacc = type(read(a, "/care-plans/day?date=" + today()).path("items"), "vacc");
        assertThat(vacc.path("heads").asInt()).isEqualTo(2);
        assertThat(vacc.path("heldCodes")).hasSize(2);
        call(write(post("/care-plans/day/assign"), a), Map.of("productionBatchId", lot, "date", today().toString(),
                "slot", vacc.path("slot").asText(), "membershipId", mai.member()), 200);
        assertThat(read(a, "/care-plans/catch-up?date=" + today().plusDays(30))).isEmpty();

        // Recovered: due a week later. Culled: no dose kept for it.
        for (String cow : List.of(sick, culled)) {
            JsonNode c = StreamSupport.stream(read(a, "/health-cases").spliterator(), false)
                    .filter(x -> x.path("cattleId").asText().equals(cow)).findFirst().orElseThrow();
            long v = call(write(post("/health-cases/" + c.path("id").asText() + "/decision"), a),
                    Map.of("action", "TREAT", "expectedVersion", c.path("version").asLong()), 200).at("/summary/version").asLong();
            call(write(post("/health-cases/" + c.path("id").asText() + "/decision"), a), cow.equals(sick)
                    ? Map.of("action", "RECOVERED", "expectedVersion", v)
                    : Map.of("action", "CULL", "note", "Không đỡ", "expectedVersion", v), 200);
        }
        assertThat(read(a, "/care-plans/catch-up?date=" + today().plusDays(6))).isEmpty();
        JsonNode due = read(a, "/care-plans/catch-up?date=" + today().plusDays(7));
        assertThat(due).hasSize(1);
        assertThat(due.get(0).path("cattleCode").asText()).isEqualTo(sickCode);
        assertThat(due.get(0).path("title").asText()).isEqualTo("Tiêm tụ huyết trùng");
        assertThat(due.get(0).path("missedOn").asText()).isEqualTo(today().toString());

        // Handed out once, for the cows due together: a vaccine task naming them.
        var give = Map.of("ids", List.of(due.get(0).path("id").asText()), "membershipId", mai.member(),
                "at", today().plusDays(7) + "T09:00:00");
        JsonNode given = call(write(post("/care-plans/catch-up/assign"), a), give, 200);
        String task = given.get(0).path("workTaskId").asText();
        assertThat(given.get(0).path("status").asText()).isEqualTo("PLANNED");
        assertThat(read(mai, "/work-tasks/" + task).path("title").asText()).isEqualTo("Tiêm bù · Tiêm tụ huyết trùng");
        assertThat(read(mai, "/work-task-specs?taskIds=" + task).get(0).path("taskType").asText()).isEqualTo("vacc");
        assertThat(read(mai, "/work-tasks/" + task + "/targets").findValuesAsText("code")).containsExactly(sickCode);
        call(write(post("/care-plans/catch-up/assign"), a), give, 409);
    }

    UUID lotWithPlan(Actor a, LocalDate start) throws Exception {
        var tasks = List.of(
                task("FEED", "Cho ăn · khẩu phần A", "06:00", 30, 1, 40),
                task("FEED", "Cho ăn · khẩu phần A", "16:00", 30, 1, 40),
                task("CARE", "Đo nhiệt độ", "07:30", 15, 1, 7),
                task("VACCINE", "Tiêm tụ huyết trùng", "15:30", 40, 1, 1));
        String template = call(write(post("/care-templates"), a), Map.of("name", "Vỗ béo 40 ngày", "lengthDays", 40,
                "phases", List.of(Map.of("name", "Cả kỳ", "fromDay", 1, "toDay", 40)), "tasks", tasks), 201).path("id").asText();
        String lot = call(write(post("/production-batches"), a), Map.of("name", "Lô T10", "startDate", start.toString()), 201).path("id").asText();
        call(write(put("/production-batches/" + lot + "/care-plan"), a), Map.of("templateId", template, "startDate", start.toString()), 200);
        return UUID.fromString(lot);
    }

    UUID barnWithCattle(Actor a, UUID lot, int heads) throws Exception {
        UUID barn = UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Chuồng A',20,'ACTIVE')", barn, a.farm());
        for (int i = 0; i < heads; i++) {
            String cow = call(write(post("/cattle"), a), Map.of("code", "A" + UUID.randomUUID().toString().substring(0, 8), "breed", "Lai Sind",
                    "sex", "MALE", "birthDate", "2024-01-01", "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000,
                    "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"), 201).path("id").asText();
            jdbc.update("update cattle set barn_id=?, production_batch_id=? where id=?", barn, lot, UUID.fromString(cow));
        }
        return barn;
    }

    static Map<String, Object> task(String kind, String title, String time, int minutes, int from, int to) {
        return Map.of("kind", kind, "title", title, "time", time, "durationMinutes", minutes, "fromDay", from, "toDay", to);
    }

    @Test
    void aWorkerReportsWorkTheyDidOnTheirOwnAndTheOwnerReviewsIt() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        LocalDateTime done = clock.now().minusMinutes(30).withNano(0);
        JsonNode spec = call(write(post("/work-tasks/self-reports"), mai), Map.of("taskType", "water",
                "title", "Thay nước máng Chuồng A", "note", "Máng bẩn, đã cọ", "doneAt", done.toString(), "durationMinutes", 20,
                "items", List.of(Map.of("index", 0, "value", true))), 201);
        UUID task = UUID.fromString(spec.path("workTaskId").asText());
        // Done on one's own is never passed automatically: the owner always sees it.
        assertThat(spec.path("taskType").asText()).isEqualTo("water");
        assertThat(spec.path("reviewLevel").asText()).isEqualTo("light");
        assertThat(spec.at("/submitted/0/value").asBoolean()).isTrue();
        JsonNode work = read(mai, "/work-tasks/" + task);
        assertThat(work.path("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(work.path("assignedMembershipId").asText()).isEqualTo(mai.member().toString());
        assertThat(work.path("title").asText()).isEqualTo("Thay nước máng Chuồng A");
        assertThat(work.path("scheduledAt").asText()).startsWith(done.minusMinutes(20).toString().substring(0, 16));
        assertThat(work.path("timingState").asText()).isEqualTo("UNSCHEDULED");
        assertThat(jdbc.queryForObject("select count(*) from work_task_review_events where work_task_id=? and event='SELF_REPORT'",
                Integer.class, task)).isEqualTo(1);

        call(write(post("/work-tasks/" + task + "/hand-in"), mai), Map.of(), 200);
        JsonNode queue = read(a, "/work-task-reviews?state=SUBMITTED");
        assertThat(queue.findValuesAsText("workTaskId")).contains(task.toString());
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        assertThat(read(a, "/work-tasks/" + task).path("status").asText()).isEqualTo("COMPLETED");
    }

    @Test
    void workThatNeedsTheOwnersSayFirstCannotBeReportedAsDone() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        String done = clock.now().minusMinutes(10).withNano(0).toString();
        for (String type : List.of("move", "sell", "cull", "vacc", "treat", "intake", "feed"))
            call(write(post("/work-tasks/self-reports"), mai), Map.of("taskType", type, "doneAt", done, "durationMinutes", 15), 400);
        // Not later than now, nor more than a day back; and not a made-up type.
        call(write(post("/work-tasks/self-reports"), mai), Map.of("taskType", "clean",
                "doneAt", clock.now().plusMinutes(30).withNano(0).toString(), "durationMinutes", 15), 400);
        call(write(post("/work-tasks/self-reports"), mai), Map.of("taskType", "clean",
                "doneAt", clock.now().minusHours(25).withNano(0).toString(), "durationMinutes", 15), 400);
        call(write(post("/work-tasks/self-reports"), mai), Map.of("taskType", "nap", "doneAt", done, "durationMinutes", 15), 400);
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=?", Integer.class, a.farm())).isZero();
    }

    @Test
    void aRetriedReportMakesOneTask() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID key = UUID.randomUUID();
        Map<String, Object> body = Map.of("taskType", "clean", "doneAt", clock.now().minusMinutes(5).withNano(0).toString(),
                "durationMinutes", 15);
        JsonNode one = call(as(post("/work-tasks/self-reports"), mai).header("Idempotency-Key", key), body, 201);
        JsonNode two = call(as(post("/work-tasks/self-reports"), mai).header("Idempotency-Key", key), body, 201);
        assertThat(two.path("workTaskId").asText()).isEqualTo(one.path("workTaskId").asText());
        assertThat(read(mai, "/work-tasks/" + one.path("workTaskId").asText()).path("title").asText()).isEqualTo("Dọn chuồng");
    }

    @Test
    void aWeighInGoesCowByCowAndEachWeightIsRecordedAsItIsTaken() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID lot = lotWithPlan(a, today().minusDays(1));
        barnWithCattle(a, lot, 3);
        List<UUID> cows = jdbc.queryForList("select id from cattle where farm_id=? order by code", UUID.class, a.farm());
        String task = taskFor(a, mai, "weigh");
        // The owner names the cows; the worker reads them in that order with their last weight.
        call(write(put("/work-tasks/" + task + "/targets"), a), Map.of("cattleIds", cows), 200);
        call(write(put("/work-tasks/" + task + "/targets"), mai), Map.of("cattleIds", cows), 403);
        JsonNode list = read(mai, "/work-tasks/" + task + "/targets");
        assertThat(list).hasSize(3);
        assertThat(list.findValuesAsText("cattleId")).containsExactly(cows.stream().map(UUID::toString).toArray(String[]::new));
        assertThat(list.get(0).path("lastWeightKg").asDouble()).isEqualTo(200.0);

        // Recording is the assignee's, while the work is under way.
        call(write(post("/work-tasks/" + task + "/targets/" + cows.get(0)), mai), Map.of("items", List.of(Map.of("index", 0, "value", 231))), 409);
        start(mai, task);
        call(write(post("/work-tasks/" + task + "/targets/" + cows.get(0)), mai), Map.of("items", List.of(Map.of("index", 0, "value", 231))), 200);
        call(write(post("/work-tasks/" + task + "/targets/" + cows.get(1)), mai), Map.of("skipped", "NOT_FOUND"), 200);
        JsonNode spec = call(write(post("/work-tasks/" + task + "/targets/" + cows.get(2)), mai),
                Map.of("items", List.of(Map.of("index", 0, "value", 244.5))), 200);
        // The task's evidence is the weights in cow order; each weigh-in is in the cow's growth record.
        assertThat(spec.at("/submitted/0/value").toString()).isEqualTo("[231,244.5]");
        assertThat(jdbc.queryForObject("select count(*) from growth_records where farm_id=?", Integer.class, a.farm())).isEqualTo(2);
        // A cow is recorded once.
        call(write(post("/work-tasks/" + task + "/targets/" + cows.get(0)), mai), Map.of("items", List.of(Map.of("index", 0, "value", 232))), 409);
        JsonNode after = read(mai, "/work-tasks/" + task + "/targets");
        assertThat(after.get(1).path("skipped").asText()).isEqualTo("NOT_FOUND");
        assertThat(after.get(0).path("doneAt").isNull()).isFalse();
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), Map.of(), 200);
        assertThat(read(a, "/work-tasks/" + task).path("status").asText()).isEqualTo("COMPLETED");
    }

    @Test
    void aHerdTemperatureCheckKeepsNormalReadingsAndOpensACaseForAFever() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID lot = lotWithPlan(a, today().minusDays(1));
        barnWithCattle(a, lot, 2);
        List<UUID> cows = jdbc.queryForList("select id from cattle where farm_id=? order by code", UUID.class, a.farm());
        // Done on their own: the worker names the cows they checked.
        JsonNode spec = call(write(post("/work-tasks/self-reports"), mai), Map.of("taskType", "temp",
                "doneAt", clock.now().minusMinutes(1).withNano(0).toString(), "durationMinutes", 30, "cattleIds", cows), 201);
        String task = spec.path("workTaskId").asText();
        assertThat(read(mai, "/work-tasks/" + task + "/targets")).hasSize(2);
        call(write(post("/work-tasks/" + task + "/targets/" + cows.get(0)), mai), Map.of("items", List.of(Map.of("index", 0, "value", 38.6))), 200);
        call(write(post("/work-tasks/" + task + "/targets/" + cows.get(1)), mai), Map.of("items", List.of(Map.of("index", 0, "value", 40.4))), 200);
        assertThat(jdbc.queryForObject("select count(*) from health_records where farm_id=?", Integer.class, a.farm())).isEqualTo(2);
        assertThat(jdbc.queryForList("select cattle_id from health_cases where farm_id=? and status<>'CLOSED'", UUID.class, a.farm()))
                .containsExactly(cows.get(1));
        // A value out of range is refused, and a cow outside the list is unknown.
        call(write(post("/work-tasks/" + task + "/targets/" + UUID.randomUUID()), mai), Map.of("items", List.of(Map.of("index", 0, "value", 38.5))), 404);
    }

    Actor owner() throws Exception {
        String n = "tacc_" + UUID.randomUUID().toString().replace("-", "");
        var d = call(post("/test/farms").with(r -> { r.setRemoteAddr(n); return r; }),
                Map.of("username", n, "email", n + "@example.test", "password", "StrongPass!123", "farmName", n), 201);
        Actor a = new Actor(d.path("token").asText(), UUID.fromString(d.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(d.at("/user/id").asText()), UUID.fromString(d.at("/user/memberships/0/id").asText()));
        actors.add(a);
        return a;
    }

    Actor worker(Actor a) throws Exception {
        Actor b = owner();
        UUID member = UUID.randomUUID();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",
                member, a.farm(), b.user());
        Actor w = new Actor(b.token(), a.farm(), b.user(), member);
        return w;
    }

    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder r, Actor a) {
        return r.header("Authorization", "Bearer " + a.token()).header("X-Farm-Id", a.farm());
    }

    MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder r, Actor a) {
        return as(r, a).header("Idempotency-Key", UUID.randomUUID());
    }

    JsonNode call(MockHttpServletRequestBuilder r, Object body, int code) throws Exception {
        if (body != null) r.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(r).andExpect(status().is(code)).andReturn().getResponse().getContentAsString()).path("data");
    }

    JsonNode read(Actor a, String path) throws Exception { return call(as(get(path), a), null, 200); }
}
