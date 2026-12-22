package com.smartcattle.core_service.integration.operations.acceptance;

import static com.smartcattle.core_service.testsupport.catalog.LotFixtures.existingLot;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import javax.imageio.ImageIO;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageStorage;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisStorageException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisPreview;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisPreviewRepository;
import com.smartcattle.core_service.integration.ai.VisionClient;
import com.smartcattle.core_service.integration.ai.VisionResult;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

/**
 * One task taxonomy for owner portal and field app (types, the evidence each needs and how it is reviewed), and a
 * lot's care plan handed out day by day: today's work of every lot, suggested to the barn's people, assigned as
 * work tasks that carry their evidence list, and the evidence a worker turns in.
 */
@SpringBootTest(properties = {
        // Every test sends whole skin sets from one address; the limit itself is the rate limiter's own tests'.
        "app.images.intake-photos-per-minute=100000"})
@AutoConfigureMockMvc
class TaskAcceptanceIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired OperationsClock clock;
    @MockitoBean VisionClient vision;
    @MockitoBean DiagnosisImageStorage storage;
    @Autowired DiagnosisPreviewRepository previews;
    @Autowired com.smartcattle.core_service.domain.operations.acceptance.ReadingSidePhotoService sidePhotoService;
    @Autowired com.smartcattle.core_service.domain.operations.acceptance.WorkerPointsService workerPoints;
    record Actor(String token, UUID farm, UUID user, UUID member) { }
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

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
        assertThat(feed.path("evidence").findValuesAsText("label")).hasSize(4).doesNotContain("Số bao đã đổ");
        assertThat(en.path("types").findValuesAsText("key")).isEqualTo(vi.path("types").findValuesAsText("key"));
        JsonNode th = call(as(get("/task-types").header("Accept-Language", "th-TH"), a), null, 200);
        assertThat(type(th, "feed").path("name").asText()).as("unshipped languages get the source").isEqualTo("Cho ăn");
    }

    @Test
    void theTaxonomyIsOneListForEveryClient() throws Exception {
        Actor a = owner();
        JsonNode tax = read(a, "/task-types");
        assertThat(tax.path("groups")).hasSize(6);
        assertThat(tax.path("types")).hasSize(19);
        // The task sheet's two groups: work on the cows (counted by the lot's cows) and site checklists.
        assertThat(subjectOf(tax, "cow")).containsExactly("intake", "move", "sell", "cull", "vacc", "deworm", "exam", "treat",
                "feed", "bath", "hoof", "readings", "herdcheck");
        // Sửa chữa is Việc khác with the owner's own steps; Dọn chuồng and Vệ sinh are a photo before and one after.
        assertThat(subjectOf(tax, "site")).containsExactly("water", "clean", "sanit", "other");
        assertThat(type(tax, "clean").path("evidence").findValuesAsText("label"))
                .containsExactly("Ảnh nền chuồng trước khi dọn", "Ảnh nền chuồng sau khi dọn");
        assertThat(type(tax, "sanit").path("evidence").findValuesAsText("label"))
                .containsExactly("Ảnh trước khi phun", "Ảnh sau khi phun");
        assertThat(subjectOf(tax, "stock")).containsExactly("stockin", "stockcount");
        // Tắm and Cắt móng are their own work, each cow photographed.
        assertThat(tax.path("types").findValuesAsText("key")).doesNotContain("groom");
        assertThat(type(tax, "bath").path("name").asText()).isEqualTo("Tắm");
        assertThat(type(tax, "hoof").path("name").asText()).isEqualTo("Cắt móng");
        assertThat(type(tax, "hoof").path("evidence").findValuesAsText("kind")).containsExactly("cam");
        JsonNode feed = type(tax, "feed");
        assertThat(feed.path("group").asText()).isEqualTo("care");
        assertThat(feed.path("reviewLevel").asText()).isEqualTo("auto");
        assertThat(feed.path("evidence").findValuesAsText("kind")).containsExactly("cam", "trough", "num", "cam");
        // Đo đếm is two kinds of work: Cập nhật thông số (a cow, some or a lot) and Kiểm tra đàn (a lot).
        assertThat(StreamSupport.stream(tax.path("types").spliterator(), false).filter(t -> t.path("group").asText().equals("measure"))
                .map(t -> t.path("key").asText())).containsExactly("readings", "herdcheck");
        assertThat(type(tax, "readings").at("/evidence/1/optional").asBoolean()).isTrue();
        assertThat(type(tax, "herdcheck").path("target").asText()).isEqualTo("Lô");
        assertThat(type(tax, "vacc").path("reviewLevel").asText()).isEqualTo("verify");
    }

    @Test
    void todaysWorkComesFromEachLotsPlanAndIsSuggestedToItsKeepersPrimaryFirst() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), lan = worker(a), tu = worker(a);
        UUID lot = lotWithPlan(a, today().minusDays(1));
        UUID barn = barnWithCattle(a, lot, 5);
        keeps(a, lot, mai, "PRIMARY");
        keeps(a, lot, lan, "HELPER");
        // Who once was given the barn is no longer who looks after its lot: only the lot's keepers are suggested.
        jdbc.update("insert into farm_worker_barns(farm_id,membership_id,barn_id) values (?,?,?)", a.farm(), tu.member(), barn);

        JsonNode day = read(a, "/care-plans/day?date=" + today());
        JsonNode items = day.path("items");
        // Day 2 of the plan: two feeds, the herd check; the day-1 vaccine is not on it.
        assertThat(items).hasSize(3);
        JsonNode first = items.get(0);
        assertThat(first.path("day").asInt()).isEqualTo(2);
        assertThat(first.path("time").asText()).startsWith("06:00");
        assertThat(first.path("taskType").asText()).isEqualTo("feed");
        assertThat(first.path("heads").asInt()).isEqualTo(5);
        assertThat(first.path("evidence").findValuesAsText("kind")).containsExactly("cam", "trough", "num", "cam");
        assertThat(type(items, "herdcheck").path("taskType").asText()).isEqualTo("herdcheck");
        // The primary keeper leads whenever free, as the plan's hand-out does.
        var suggested = StreamSupport.stream(items.spliterator(), false).map(i -> i.path("suggestedMembershipId").asText()).distinct().toList();
        assertThat(suggested).containsExactly(mai.member().toString());
        assertThat(read(mai, "/care-plans/day?date=" + today()).path("items")).hasSize(3);
    }

    @Test
    void aPersonBusyAtThatTimeIsNotSuggestedEvenWithFewerMinutes() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), lan = worker(a);
        UUID lot = lotWithPlan(a, today().minusDays(1));
        UUID barn = barnWithCattle(a, lot, 5);
        keeps(a, lot, mai, "PRIMARY");
        keeps(a, lot, lan, "HELPER");
        // Mai, the primary, is busy at 06:00: the 06:00 feed goes to Lan, the other keeper, who is free then.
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

    @Test
    void aLotsKeepersGetItsPlanHandedOutAWeekAheadAsOneSharedTask() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), lan = worker(a), tu = worker(a);
        UUID lot = lotWithPlan(a, today());
        barnWithCattle(a, lot, 4);
        // The owner names the lot's two keepers: its plan is handed out a week ahead, each item one task for both.
        JsonNode keepers = call(write(put("/production-batches/" + lot + "/keepers"), a),
                Map.of("membershipIds", List.of(mai.member(), lan.member()), "fromDate", today().toString()), 200);
        assertThat(keepers.findValuesAsText("role")).containsExactly("PRIMARY", "HELPER");
        JsonNode tomorrow = read(a, "/care-plans/day?date=" + today().plusDays(1)).path("items");
        assertThat(tomorrow).hasSize(3);
        for (JsonNode item : tomorrow) {
            assertThat(item.path("workTaskId").asText()).isNotBlank();
            assertThat(item.path("assignedMembershipId").asText()).isEqualTo(mai.member().toString());
            assertThat(item.path("helperMembershipIds").get(0).asText()).isEqualTo(lan.member().toString());
        }
        assertThat(read(a, "/care-plans/day?date=" + today().plusDays(6)).path("items").get(0).path("workTaskId").asText()).isNotBlank();
        JsonNode later = read(a, "/care-plans/day?date=" + today().plusDays(7)).path("items").get(0).path("workTaskId");
        assertThat(later.isNull() || later.isMissingNode()).isTrue();

        // The helper sees and opens the shared work as their own; a worker outside the lot does not.
        String from = today().plusDays(1) + "T00:00:00", to = today().plusDays(1) + "T23:59:59";
        assertThat(read(lan, "/work-tasks?from=" + from + "&to=" + to + "&size=50").path("items")).hasSize(3);
        String shared = tomorrow.get(0).path("workTaskId").asText();
        read(lan, "/work-tasks/" + shared);
        call(as(get("/work-tasks/" + shared), tu), null, 404);
        JsonNode spec = read(lan, "/work-task-specs?taskIds=" + shared);
        assertThat(spec.get(0).path("helperMembershipIds").get(0).asText()).isEqualTo(lan.member().toString());

        // Handing out again adds nothing, and work the owner called off is not given again.
        long handed = planTasks(lot);
        call(write(post("/care-plans/hand-out"), a), Map.of("from", today().toString(), "days", 7), 200);
        assertThat(planTasks(lot)).isEqualTo(handed);
        call(write(post("/work-tasks/" + shared + "/cancel"), a), Map.of("expectedVersion", version(a, shared), "reason", "Không cần"), 200);
        call(write(post("/care-plans/hand-out"), a), Map.of("from", today().toString(), "days", 7), 200);
        assertThat(planTasks(lot)).isEqualTo(handed);
    }

    @Test
    void changingALotsPlanReplacesItsUnstartedWorkAndRemovingItTakesTheWorkAway() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID lot = lotWithPlan(a, today());
        barnWithCattle(a, lot, 4);
        call(write(put("/production-batches/" + lot + "/keepers"), a),
                Map.of("membershipIds", List.of(mai.member()), "fromDate", today().toString()), 200);
        LocalDate tomorrow = today().plusDays(1);
        String morning = planItem(a, tomorrow, "06:00|Cho ăn · khẩu phần A").path("workTaskId").asText();
        String herd = planItem(a, tomorrow, "16:30|Kiểm tra đàn").path("workTaskId").asText();
        String later = planItem(a, today().plusDays(5), "06:00|Cho ăn · khẩu phần A").path("workTaskId").asText();

        // The morning feeding moves to 07:00 on days 2 to 4 (the lot's own method from then, named).
        var seven = new HashMap<String, Object>(task("FEED", "Cho ăn · khẩu phần A", "07:00", 30, 1, 1));
        call(write(post("/production-batches/" + lot + "/care-plan/edits"), a), Map.of("slot", "06:00|Cho ăn · khẩu phần A",
                "fromDay", 2, "toDay", 4, "task", seven, "newMethodName", "Vỗ béo · Lô T10"), 200);
        // Its work not started yet is called off, saying why, and handed out again as the plan now has it; the rest stays.
        JsonNode called = read(a, "/work-tasks/" + morning);
        assertThat(called.path("status").asText()).isEqualTo("CANCELLED");
        assertThat(called.path("cancellationReason").asText()).isEqualTo("Lịch lô đã đổi");
        String moved = planItem(a, tomorrow, "07:00|Cho ăn · khẩu phần A").path("workTaskId").asText();
        assertThat(moved).isNotBlank().isNotEqualTo(morning);
        assertThat(read(a, "/work-tasks/" + moved).path("assignedMembershipId").asText()).isEqualTo(mai.member().toString());
        assertThat(read(a, "/care-plans/day?date=" + tomorrow).path("items").findValuesAsText("slot"))
                .doesNotContain("06:00|Cho ăn · khẩu phần A");
        assertThat(planItem(a, tomorrow, "16:30|Kiểm tra đàn").path("workTaskId").asText()).isEqualTo(herd);
        assertThat(planItem(a, today().plusDays(5), "06:00|Cho ăn · khẩu phần A").path("workTaskId").asText()).isEqualTo(later);

        // The evening feeding keeps its time and name, two bags a head on days 2 to 3: given again all the same.
        String evening = planItem(a, tomorrow, "16:00|Cho ăn · khẩu phần A").path("workTaskId").asText();
        var twoBags = new HashMap<String, Object>(task("FEED", "Cho ăn · khẩu phần A", "16:00", 30, 1, 1));
        twoBags.putAll(Map.of("quantity", 2, "unit", "bao/con"));
        call(write(post("/production-batches/" + lot + "/care-plan/edits"), a), Map.of("slot", "16:00|Cho ăn · khẩu phần A",
                "fromDay", 2, "toDay", 3, "task", twoBags), 200);
        assertThat(read(a, "/work-tasks/" + evening).path("status").asText()).isEqualTo("CANCELLED");
        JsonNode again = planItem(a, tomorrow, "16:00|Cho ăn · khẩu phần A");
        assertThat(again.path("workTaskId").asText()).isNotBlank().isNotEqualTo(evening);
        assertThat(read(a, "/work-tasks/" + again.path("workTaskId").asText()).path("status").asText()).isEqualTo("PLANNED");

        // Taking the plan off the lot takes its work not started yet with it: nothing is left behind.
        call(write(delete("/production-batches/" + lot + "/care-plan"), a), null, 200);
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=? and status='PLANNED'", Long.class, a.farm())).isZero();
        assertThat(read(a, "/work-tasks/" + herd).path("cancellationReason").asText()).isEqualTo("Lịch lô đã bỏ");
    }

    @Test
    void theOwnerMayHandALotBackAndForthBetweenKeepers() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), bao = worker(a);
        UUID lot = lotWithPlan(a, today());
        barnWithCattle(a, lot, 2);
        String path = "/production-batches/" + lot + "/keepers";
        // Mai, then Bảo, then Mai again, then Bảo again: each change moves the work not started yet, never refused.
        for (Actor who : List.of(mai, bao, mai, bao))
            call(write(put(path), a), Map.of("membershipIds", List.of(who.member()), "fromDate", today().toString()), 200);
        String check = planItem(a, today().plusDays(1), "16:30|Kiểm tra đàn").path("workTaskId").asText();
        assertThat(read(a, "/work-tasks/" + check).path("assignedMembershipId").asText()).isEqualTo(bao.member().toString());
    }

    // ---------------------------------------------------------------- bàn giao lô (spec 2026-11-29-ban-giao-lo-design)

    /** A lot on its plan with two cows, kept by one worker: tomorrow's feedings and herd check handed to them. */
    record HandoverLot(UUID lot, String feed, String evening, String check) { }

    HandoverLot keptBy(Actor a, Actor keeper) throws Exception {
        UUID lot = lotWithPlan(a, today());
        barnWithCattle(a, lot, 2);
        call(write(put("/production-batches/" + lot + "/keepers"), a), keepersBody(keeper), 200);
        LocalDate tomorrow = today().plusDays(1);
        return new HandoverLot(lot, planItem(a, tomorrow, "06:00|Cho ăn · khẩu phần A").path("workTaskId").asText(),
                planItem(a, tomorrow, "16:00|Cho ăn · khẩu phần A").path("workTaskId").asText(),
                planItem(a, tomorrow, "16:30|Kiểm tra đàn").path("workTaskId").asText());
    }

    Map<String, Object> keepersBody(Actor... who) {
        return new HashMap<>(Map.of("membershipIds", java.util.Arrays.stream(who).map(Actor::member).toList(), "fromDate", today().toString()));
    }

    /** Today's own plan items called off, so work moved into today's hours never meets them, whatever the hour the test runs. */
    void cancelTodaysItems(Actor a) throws Exception {
        // A status-only update leaves reservations behind when the test runs during a planned shift.
        var tasks = jdbc.queryForList("""
                select t.id from work_tasks t join work_task_specs s on s.farm_id=t.farm_id and s.work_task_id=t.id
                where t.farm_id=? and s.plan_date=? and t.status='PLANNED'
                """, UUID.class, a.farm(), today());
        for (UUID id : tasks) {
            call(write(post("/work-tasks/" + id + "/cancel"), a),
                    Map.of("expectedVersion", version(a, id.toString()), "reason", "Test handover"), 200);
        }
        assertThat(jdbc.queryForObject("""
                select count(*) from work_time_slots slot
                join work_tasks t on t.farm_id=slot.farm_id and t.time_slot_id=slot.id
                join work_task_specs s on s.farm_id=t.farm_id and s.work_task_id=t.id
                where t.farm_id=? and s.plan_date=? and slot.state='RESERVED'
                """, Long.class, a.farm(), today())).isZero();
    }

    String assignee(Actor a, String task) throws Exception { return read(a, "/work-tasks/" + task).path("assignedMembershipId").asText(); }

    static String outcome(JsonNode handover, String task) {
        for (JsonNode i : handover.path("items")) if (i.path("taskId").asText().equals(task)) return i.path("outcome").asText();
        return null;
    }

    String errorCode(MockHttpServletRequestBuilder r, Object body, int expected) throws Exception {
        if (body != null) r.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(r).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString()).path("code").asText();
    }

    @Test
    void aHandoverMovesWorkNotStartedKeepsStartedWorkAndIsDoneOnce() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), bao = worker(a);
        HandoverLot l = keptBy(a, mai);
        start(a, l.feed());
        String path = "/production-batches/" + l.lot() + "/keepers";

        // Seen first: what would happen, nothing written.
        JsonNode preview = call(write(post(path + "/preview"), a), keepersBody(bao), 200);
        assertThat(outcome(preview, l.feed())).isEqualTo("KEPT_STARTED");
        assertThat(outcome(preview, l.check())).isEqualTo("MOVED");
        assertThat(assignee(a, l.check())).isEqualTo(mai.member().toString());

        // Done, then sent again with the same key (a retry): one handover, the same answer.
        String key = UUID.randomUUID().toString();
        JsonNode done = call(as(put(path), a).header("Idempotency-Key", key), keepersBody(bao), 200);
        JsonNode again = call(as(put(path), a).header("Idempotency-Key", key), keepersBody(bao), 200);
        assertThat(again.path("id").asText()).isEqualTo(done.path("id").asText());
        assertThat(done.path("moved").asInt()).isEqualTo(preview.path("moved").asInt()).isPositive();
        assertThat(done.path("kept").asInt()).isEqualTo(1);
        assertThat(done.path("keepers").findValuesAsText("membershipId")).containsExactly(bao.member().toString());
        assertThat(assignee(a, l.check())).isEqualTo(bao.member().toString());
        assertThat(assignee(a, l.evening())).isEqualTo(bao.member().toString());
        assertThat(assignee(a, l.feed())).isEqualTo(mai.member().toString());
        assertThat(jdbc.queryForObject("select count(*) from lot_handovers where id=?::uuid", Long.class, done.path("id").asText())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select outcome from lot_handover_items where work_task_id=?::uuid", String.class, l.feed()))
                .isEqualTo("KEPT_STARTED");
    }

    @Test
    void oneWorkerKeepsOneRunningLotAtATime() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), bao = worker(a);
        HandoverLot l = keptBy(a, mai);
        String other = existingLot(jdbc, a.farm(), "Lô T11", today().toString()).toString();
        assertThat(errorCode(write(put("/production-batches/" + other + "/keepers"), a), keepersBody(mai), 409)).isEqualTo("KEEPER_TAKEN");
        // The database holds the rule too.
        assertThatThrownBy(() -> jdbc.update("""
                insert into lot_keepers(id,farm_id,production_batch_id,membership_id,role,from_date) values (?,?,?,?,'PRIMARY',?)""",
                UUID.randomUUID(), a.farm(), UUID.fromString(other), mai.member(), today())).isInstanceOf(DataAccessException.class);
        // Once Mai hands her lot over she may keep the other one.
        call(write(put("/production-batches/" + l.lot() + "/keepers"), a), keepersBody(bao), 200);
        call(write(put("/production-batches/" + other + "/keepers"), a), keepersBody(mai), 200);
    }

    @Test
    void aHandoverOnStaleKeepersOrOfAFinishedLotIsRefused() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), bao = worker(a), tu = worker(a);
        HandoverLot l = keptBy(a, mai);
        String path = "/production-batches/" + l.lot() + "/keepers";
        // The owner still sees Mai, but another tab gave the lot to Bảo meanwhile.
        call(write(put(path), a), keepersBody(bao), 200);
        var stale = keepersBody(tu);
        stale.put("basedOn", List.of(mai.member()));
        assertThat(errorCode(write(put(path), a), stale, 409)).isEqualTo("KEEPERS_CHANGED");
        // A finished lot keeps who it had.
        jdbc.update("update production_batches set status='COMPLETED' where id=?", l.lot());
        call(write(put(path), a), keepersBody(tu), 409);
    }

    @Test
    void workAlreadyLateStaysWithItsKeeperUnlessTheOwnerMovesItAndTheLatenessStaysTheirs() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), bao = worker(a);
        HandoverLot l = keptBy(a, mai);
        cancelTodaysItems(a);
        // The plan runs from the lot's first day: Mai held the morning feeding all along and it is past its end, not done.
        LocalDateTime from = clock.now().minusMinutes(90).withNano(0), to = from.plusMinutes(30);
        jdbc.update("update work_tasks set scheduled_at=?, due_at=?, planned_starts_at=?, planned_ends_at=? where id=?::uuid",
                from, to, from, to, l.feed());
        // The herd check has begun (past its start) but is not past its end: nobody is late with it yet.
        LocalDateTime begun = clock.now().minusMinutes(10).withNano(0), ends = begun.plusMinutes(40);
        jdbc.update("update work_tasks set scheduled_at=?, due_at=?, planned_starts_at=?, planned_ends_at=? where id=?::uuid",
                begun, ends, begun, ends, l.check());
        String path = "/production-batches/" + l.lot() + "/keepers";
        JsonNode seen = call(write(post(path + "/preview"), a), keepersBody(bao), 200);
        assertThat(outcome(seen, l.feed())).isEqualTo("KEPT_OVERDUE");
        assertThat(outcome(seen, l.check())).isEqualTo("KEPT_OVERDUE");

        var move = keepersBody(bao);
        move.put("overdue", "MOVE");
        JsonNode done = call(write(put(path), a), move, 200);
        assertThat(outcome(done, l.feed())).isEqualTo("MOVED");
        assertThat(outcome(done, l.check())).isEqualTo("MOVED");
        assertThat(assignee(a, l.feed())).isEqualTo(bao.member().toString());
        // The lateness is Mai's, from before the handover; Bảo does the work and is never charged for it.
        workerPoints.chargeLate(clock.now().plusHours(2), 100);
        assertThat(jdbc.queryForList("""
                select membership_id from worker_points where work_task_id=?::uuid and kind in ('LATE_NORMAL','LATE_URGENT')""",
                UUID.class, l.feed())).containsExactly(mai.member());
        assertThat(jdbc.queryForObject("select late_excused_at is null from work_task_specs where work_task_id=?::uuid", Boolean.class,
                l.feed())).isTrue();
        // The work only begun when handed over is Bảo's to finish in time: late after its end, it is his.
        assertThat(jdbc.queryForList("""
                select membership_id from worker_points where work_task_id=?::uuid and kind in ('LATE_NORMAL','LATE_URGENT')""",
                UUID.class, l.check())).containsExactly(bao.member());
    }

    @Test
    void workTheNewKeeperHasNoTimeForIsLeftForTheOwner() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), bao = worker(a);
        HandoverLot l = keptBy(a, mai);
        LocalDate tomorrow = today().plusDays(1);
        call(write(post("/work-tasks"), a), Map.of("title", "Việc khác", "scheduledAt", tomorrow + "T05:45:00", "dueAt", tomorrow + "T06:45:00",
                "busyUntil", tomorrow + "T06:45:00", "priority", "NORMAL", "assignedMembershipId", bao.member()), 201);
        JsonNode done = call(write(put("/production-batches/" + l.lot() + "/keepers"), a), keepersBody(bao), 200);
        assertThat(outcome(done, l.feed())).isEqualTo("LEFT_BUSY");
        assertThat(done.path("left").asInt()).isEqualTo(1);
        assertThat(assignee(a, l.feed())).isEqualTo(mai.member().toString());
        assertThat(assignee(a, l.check())).isEqualTo(bao.member().toString());
    }

    @Test
    void theOldKeeperWhoDidMovedWorkOfflineGetsItBackUnlessTheNewKeeperStartedIt() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), bao = worker(a);
        HandoverLot l = keptBy(a, mai);
        cancelTodaysItems(a);
        // Two of the lot's items brought to the next half hour, so a worker may open them.
        LocalDateTime now = clock.now().withNano(0);
        jdbc.update("update work_tasks set scheduled_at=?, due_at=?, planned_starts_at=?, planned_ends_at=? where id=?::uuid",
                now.plusMinutes(5), now.plusMinutes(15), now.plusMinutes(5), now.plusMinutes(15), l.feed());
        jdbc.update("update work_tasks set scheduled_at=?, due_at=?, planned_starts_at=?, planned_ends_at=? where id=?::uuid",
                now.plusMinutes(16), now.plusMinutes(26), now.plusMinutes(16), now.plusMinutes(26), l.check());
        long seen = version(mai, l.feed()), seenCheck = version(mai, l.check());
        JsonNode done = call(write(put("/production-batches/" + l.lot() + "/keepers"), a), keepersBody(bao), 200);
        assertThat(outcome(done, l.feed())).isEqualTo("MOVED");
        assertThat(outcome(done, l.check())).isEqualTo("MOVED");

        // Bảo opens the herd check; Mai, offline with what she saw before, opens both.
        start(bao, l.check());
        call(write(post("/work-tasks/" + l.feed() + "/start"), mai), Map.of("expectedVersion", seen), 200);
        assertThat(assignee(a, l.feed())).isEqualTo(mai.member().toString());
        assertThat(read(a, "/work-tasks/" + l.feed()).path("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(jdbc.queryForObject("""
                select outcome from lot_handover_items where work_task_id=?::uuid order by recorded_at desc limit 1""", String.class, l.feed()))
                .isEqualTo("TAKEN_BACK");
        assertThat(errorCode(write(post("/work-tasks/" + l.check() + "/start"), mai), Map.of("expectedVersion", seenCheck), 409))
                .isEqualTo("TASK_REASSIGNED");
    }

    @Test
    void aKeeperLeavingTheFarmHandsTheirLotToWhoTakesTheirWork() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), bao = worker(a);
        HandoverLot l = keptBy(a, mai);
        String path = "/farms/" + a.farm() + "/workers/" + mai.member() + "/offboard";
        long v = jdbc.queryForObject("select version from farm_memberships where id=?", Long.class, mai.member());
        var body = new HashMap<String, Object>(Map.of("leftOn", today().toString(), "reason", "RESIGNED", "expectedVersion", v));
        assertThat(errorCode(write(post(path), a), body, 409)).isEqualTo("KEEPER_HAS_LOT");
        body.put("handoverMembershipId", bao.member());
        call(write(post(path), a), body, 200);
        assertThat(read(a, "/production-batches/" + l.lot() + "/keepers").findValuesAsText("membershipId")).containsExactly(bao.member().toString());
        assertThat(assignee(a, l.check())).isEqualTo(bao.member().toString());
    }

    // ---------------------------------------------------------------- trạng thái việc (spec 2026-11-29-trang-thai-viec-design)

    /** The task's times moved: it started and ended this long ago (minutes). */
    void ranAgo(String task, int startedAgo, int length) {
        LocalDateTime from = clock.now().minusMinutes(startedAgo).withNano(0), to = from.plusMinutes(length);
        jdbc.update("update work_tasks set scheduled_at=?, due_at=?, planned_starts_at=?, planned_ends_at=? where id=?::uuid",
                from, to, from, to, task);
    }

    static JsonNode phaseOf(JsonNode phases, String task) {
        for (JsonNode i : phases.path("items")) if (i.path("taskId").asText().equals(task)) return i;
        throw new AssertionError("no phase for " + task);
    }

    long journal(String task) {
        return jdbc.queryForObject("select count(*) from sync_change_logs where entity_id=?::uuid", Long.class, task);
    }

    @Test
    void theServerSaysEachTasksPhaseAndLatenessToWhoMaySeeIt() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), bao = worker(a);
        String late = taskFor(a, mai, "stockcount"), other = taskFor(a, bao, "stockcount");
        ranAgo(late, 50, 30);
        JsonNode all = read(a, "/work-tasks/phases?ids=" + late + "," + other);
        assertThat(all.path("serverTime").asText()).isNotBlank();
        JsonNode item = phaseOf(all, late);
        // Not started, past its end: still to start, and late (the scan charges it within minutes).
        assertThat(item.path("phase").asText()).isEqualTo("DUE");
        assertThat(item.at("/lateness/kind").asText()).isEqualTo("OVERDUE");
        assertThat(item.at("/lateness/minutes").asInt()).isBetween(19, 21);
        assertThat(item.path("dueAt").asText()).isNotBlank();
        assertThat(phaseOf(all, other).path("phase").asText()).isEqualTo("UPCOMING");
        // A worker hears of their own work only.
        assertThat(read(mai, "/work-tasks/phases?ids=" + late + "," + other).path("items").findValuesAsText("taskId")).containsExactly(late);
        call(as(get("/work-tasks/phases"), a), null, 400);
    }

    @Test
    void workHandedInAfterItsEndIsChargedAtOnceAndTheSyncJournalHearsOfEachReview() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        String task = taskFor(a, mai, "stockcount");
        ranAgo(task, 50, 30);
        start(mai, task);
        call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 0, "value", 38))), 200);
        long before = journal(task);
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 200);
        // Charged as it is handed in, not left to a scan that no longer sees it (handed-in work is not scanned).
        assertThat(jdbc.queryForList("select membership_id from worker_points where work_task_id=?::uuid and kind='LATE_NORMAL'",
                UUID.class, task)).containsExactly(mai.member());
        JsonNode in = phaseOf(read(a, "/work-tasks/phases?ids=" + task), task);
        assertThat(in.path("phase").asText()).isEqualTo("SUBMITTED");
        assertThat(in.at("/lateness/kind").asText()).isEqualTo("OVERDUE");
        assertThat(in.at("/lateness/charged").asBoolean()).isTrue();
        assertThat(journal(task)).isGreaterThan(before);

        long handed = journal(task);
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "RETURN", "note", "Đếm lại"), 200);
        assertThat(phaseOf(read(mai, "/work-tasks/phases?ids=" + task), task).path("phase").asText()).isEqualTo("RETURNED");
        assertThat(journal(task)).isGreaterThan(handed);
    }

    @Test
    void aWorkerReadsTheirTasksHandInsAndDecisionsNewestFirstAndNobodyElsesHistory() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), bao = worker(a);
        String task = taskFor(a, mai, "stockcount");
        start(mai, task);
        call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 0, "value", 38))), 200);
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), Map.of("note", "Đếm đủ"), 200);
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "RETURN", "note", "Đếm lại"), 200);
        call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 0, "value", 40))), 200);
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 200);
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 200);

        JsonNode h = read(mai, "/work-tasks/" + task + "/history");
        assertThat(h.findValuesAsText("event")).containsExactly("ACCEPT", "HAND_IN", "RETURN", "HAND_IN");
        assertThat(h.findValuesAsText("attempt")).containsExactly("2", "2", "1", "1");
        assertThat(h.get(2).path("note").asText()).isEqualTo("Đếm lại");
        assertThat(h.get(3).path("note").asText()).isEqualTo("Đếm đủ");
        assertThat(h.get(3).path("actorName").asText()).isNotBlank();
        // What was handed in each time stays as it was: the first count, then the second.
        assertThat(h.get(3).at("/submitted/0/value").asInt()).isEqualTo(38);
        assertThat(h.get(1).at("/submitted/0/value").asInt()).isEqualTo(40);
        assertThat(read(a, "/work-tasks/" + task + "/history")).hasSize(4);
        // Another worker's task is not theirs to read.
        call(as(get("/work-tasks/" + task + "/history"), bao), null, 404);
    }

    @Test
    void aLotsWorkNotHandedInFollowsTheCowsOfTheLot() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID lot = lotWithPlan(a, today());
        UUID barn = barnWithCattle(a, lot, 3);
        call(write(put("/production-batches/" + lot + "/keepers"), a),
                Map.of("membershipIds", List.of(mai.member()), "fromDate", today().toString()), 200);
        String check = planItem(a, today().plusDays(1), "16:30|Kiểm tra đàn").path("workTaskId").asText();
        JsonNode first = read(a, "/work-tasks/" + check + "/targets");
        assertThat(first).hasSize(3);

        // A cow comes into the lot, one leaves it, and one already looked at leaves too.
        UUID newcomer = UUID.fromString(call(write(post("/cattle"), a), Map.of("code", "N" + UUID.randomUUID().toString().substring(0, 8),
                "breed", "Lai Sind", "sex", "MALE", "birthDate", "2024-01-01", "source", "Purchased", "entryDate", "2026-01-01",
                "purchasePrice", 1000, "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"), 201).path("id").asText());
        jdbc.update("update cattle set barn_id=?, production_batch_id=? where id=?", barn, lot, newcomer);
        UUID gone = UUID.fromString(first.get(0).path("cattleId").asText());
        UUID seen = UUID.fromString(first.get(1).path("cattleId").asText());
        jdbc.update("update work_task_targets set done_at=now(), ok=true where work_task_id=?::uuid and cattle_id=?", check, seen);
        jdbc.update("update cattle set production_batch_id=null where id in (?,?)", gone, seen);

        var now = read(a, "/work-tasks/" + check + "/targets").findValuesAsText("cattleId");
        assertThat(now).contains(newcomer.toString(), seen.toString()).doesNotContain(gone.toString()).hasSize(3);
    }

    /** A keeper of the lot from yesterday on, written as it stands (no hand-out runs). */
    void keeps(Actor a, UUID lot, Actor who, String role) {
        jdbc.update("insert into lot_keepers(id,farm_id,production_batch_id,membership_id,role,from_date) values (?,?,?,?,?,?)",
                UUID.randomUUID(), a.farm(), lot, who.member(), role, today().minusDays(1));
    }

    JsonNode planItem(Actor a, LocalDate date, String slot) throws Exception {
        for (JsonNode i : read(a, "/care-plans/day?date=" + date).path("items")) if (i.path("slot").asText().equals(slot)) return i;
        throw new AssertionError("no " + slot + " on " + date);
    }

    @Test
    void aLotPlansWorkMovesWithinItsDayButNeverToAnotherDay() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID lot = lotWithPlan(a, today());
        barnWithCattle(a, lot, 4);
        call(write(put("/production-batches/" + lot + "/keepers"), a),
                Map.of("membershipIds", List.of(mai.member()), "fromDate", today().toString()), 200);
        String check = planItem(a, today().plusDays(1), "16:30|Kiểm tra đàn").path("workTaskId").asText();
        LocalDate day = today().plusDays(1);

        // The same day, later: fine.
        JsonNode later = call(write(patch("/work-tasks/" + check), a), Map.of("expectedVersion", version(a, check),
                "scheduledAt", day.atTime(17, 35).toString(), "busyUntil", day.atTime(18, 5).toString(),
                "dueAt", day.atTime(18, 5).toString()), 200);
        assertThat(later.path("scheduledAt").asText()).startsWith(day + "T17:35");
        // Another day: refused, the plan keeps its day (the owner postpones it through the plan instead).
        var away = Map.of("expectedVersion", version(a, check), "scheduledAt", day.plusDays(1).atTime(17, 35).toString(),
                "busyUntil", day.plusDays(1).atTime(18, 5).toString(), "dueAt", day.plusDays(1).atTime(18, 5).toString());
        JsonNode refused = json.readTree(mvc.perform(write(patch("/work-tasks/" + check), a).contentType("application/json")
                .content(json.writeValueAsString(away))).andExpect(status().isConflict()).andReturn().getResponse().getContentAsString());
        assertThat(refused.path("code").asText()).isEqualTo("PLAN_TASK_DAY_FIXED");
        assertThat(read(a, "/work-tasks/" + check).path("scheduledAt").asText()).startsWith(day + "T17:35");

        // Work outside any plan still moves to another day.
        // A worker who keeps no lot: a task starting in five minutes must not overlap the lot's planned slots
        // (it did whenever the suite ran shortly before a planned visit, e.g. 16:30 Vietnam time on CI).
        String own = taskFor(a, worker(a), "stockcount");
        LocalDateTime next = clock.now().plusDays(2).withHour(9).withMinute(0).withSecond(0).withNano(0);
        call(write(patch("/work-tasks/" + own), a), Map.of("expectedVersion", version(a, own), "scheduledAt", next.toString(),
                "busyUntil", next.plusMinutes(30).toString(), "dueAt", next.plusMinutes(30).toString()), 200);
    }

    @Test
    void newKeepersFromADateTakeTheRestOfThePlan() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), lan = worker(a), tu = worker(a);
        UUID lot = lotWithPlan(a, today());
        barnWithCattle(a, lot, 4);
        String path = "/production-batches/" + lot + "/keepers";
        call(write(put(path), a), Map.of("membershipIds", List.of(mai.member(), lan.member()), "fromDate", today().toString()), 200);
        // Mai and Lan leave the lot after two more days; Tư takes it alone from the third.
        LocalDate handover = today().plusDays(3);
        call(write(put(path), a), Map.of("membershipIds", List.of(tu.member()), "fromDate", handover.toString()), 200);

        JsonNode before = read(a, "/care-plans/day?date=" + handover.minusDays(1)).path("items").get(0);
        assertThat(before.path("assignedMembershipId").asText()).isEqualTo(mai.member().toString());
        for (JsonNode item : read(a, "/care-plans/day?date=" + handover).path("items")) {
            assertThat(item.path("assignedMembershipId").asText()).isEqualTo(tu.member().toString());
            assertThat(item.path("helperMembershipIds")).isEmpty();
        }
        JsonNode history = read(a, path);
        assertThat(history).hasSize(3);
        for (JsonNode row : history) {
            if (row.path("membershipId").asText().equals(tu.member().toString())) {
                assertThat(row.path("fromDate").asText()).isEqualTo(handover.toString());
                assertThat(row.path("toDate").isNull()).isTrue();
            } else assertThat(row.path("toDate").asText()).isEqualTo(handover.minusDays(1).toString());
        }

        // One or two keepers, the farm's own workers, never from a day gone by; the owner's word only.
        call(write(put(path), a), Map.of("membershipIds", List.of(mai.member(), lan.member(), tu.member()), "fromDate", handover.toString()), 400);
        call(write(put(path), a), Map.of("membershipIds", List.of(UUID.randomUUID()), "fromDate", handover.toString()), 400);
        call(write(put(path), a), Map.of("membershipIds", List.of(mai.member()), "fromDate", today().minusDays(1).toString()), 400);
        call(write(put(path), mai), Map.of("membershipIds", List.of(mai.member()), "fromDate", handover.toString()), 403);
    }

    @Test
    void cowsComeInOnlyIntoAnEmptyBarn() throws Exception {
        Actor a = owner();
        Actor bao = worker(a);
        call(write(post("/ear-tags"), a), Map.of("codes", List.of("VN-0101", "VN-0102", "VN-0103")), 200);
        String method = call(write(post("/care-templates"), a), Map.of("name", "Vỗ béo 90 ngày", "lengthDays", 90,
                "phases", List.of(Map.of("name", "Cả kỳ", "fromDay", 1, "toDay", 90)),
                "tasks", List.of(task("CLEAN", "Dọn chuồng", "17:00", 30, 1, 90))), 201).path("id").asText();
        // A barn running a lot (1 chuồng = 1 lô) and an empty one.
        UUID lot = existingLot(jdbc, a.farm(), "Lô đang nuôi", today().toString());
        UUID taken = barnWithCattle(a, lot, 2);
        jdbc.update("update production_batches set barn_id=? where id=?", taken, lot);
        UUID empty = UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Chuồng trống',20,'ACTIVE')", empty, a.farm());
        String at = clock.now().plusMinutes(5).withNano(0).format(LOCAL), until = clock.now().plusHours(2).withNano(0).format(LOCAL);
        var give = new HashMap<String, Object>(Map.of("breed", "Brahman lai", "careTemplateId", method, "earTagCodes", List.of("VN-0101"),
                "barnId", taken, "source", "HTX Tân Lập", "pricePerHead", 18000000, "scheduledAt", at, "busyUntil", until,
                "assignedMembershipId", bao.member(), "ageMonths", 14));

        call(write(post("/intake-orders"), a), give, 409);
        give.put("barnId", empty);
        call(write(post("/intake-orders"), a), give, 201);
        var summaries = read(a, "/barns/overview").path("barns");
        var reserved = java.util.stream.StreamSupport.stream(summaries.spliterator(), false)
                .filter(row -> empty.toString().equals(row.path("id").asText())).findFirst().orElseThrow();
        assertThat(reserved.path("lotId").isNull()).isTrue();
        assertThat(reserved.path("intakePending").asBoolean()).isTrue();
        var barns = read(bao, "/barns").path("items");
        var pendingBarn = StreamSupport.stream(barns.spliterator(), false)
                .filter(row -> empty.toString().equals(row.path("id").asText())).findFirst().orElseThrow();
        assertThat(pendingBarn.path("lotId").isNull()).isTrue();
        assertThat(pendingBarn.path("intakePending").asBoolean()).isTrue();
        var activeLotBarn = StreamSupport.stream(barns.spliterator(), false)
                .filter(row -> taken.toString().equals(row.path("id").asText())).findFirst().orElseThrow();
        assertThat(activeLotBarn.path("lotId").asText()).isEqualTo(lot.toString());
        assertThat(activeLotBarn.path("intakePending").asBoolean()).isFalse();
        // Another intake into the barn while the first is still to come is refused too.
        give.put("earTagCodes", List.of("VN-0102"));
        call(write(post("/intake-orders"), a), give, 409);
    }

    @Test
    void theOwnerGivesAnIntakeOfTaggedCowsToWeighCheckAndPen() throws Exception {
        Actor a = owner();
        Actor bao = worker(a), hung = worker(a);
        var tags = java.util.stream.IntStream.rangeClosed(1, 10).mapToObj(i -> String.format("VN-%04d", i)).toList();
        call(write(post("/ear-tags"), a), Map.of("codes", tags), 200);
        UUID barn = UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Chuồng A',20,'ACTIVE')", barn, a.farm());
        String method = call(write(post("/care-templates"), a), Map.of("name", "Vỗ béo Brahman 90 ngày", "lengthDays", 90, "breed", "Brahman lai",
                "phases", List.of(Map.of("name", "Cả kỳ", "fromDay", 1, "toDay", 90)),
                "tasks", List.of(task("FEED", "Cho ăn", "06:00", 30, 1, 90))), 201).path("id").asText();
        String at = clock.now().plusMinutes(5).withNano(0).format(LOCAL), until = clock.now().plusHours(2).withNano(0).format(LOCAL);
        var give = new HashMap<String, Object>(Map.of("breed", "Brahman lai", "careTemplateId", method, "earTagCodes", tags,
                "barnId", barn, "source", "HTX Tân Lập", "pricePerHead", 18000000, "scheduledAt", at, "busyUntil", until,
                "assignedMembershipId", bao.member(), "helperMembershipIds", List.of(hung.member())));
        give.put("ageMonths", 14);

        // The owner gives the intake: ten lines, one tag each, the barn suggested on each, the task shared with Hùng.
        JsonNode order = call(write(post("/intake-orders"), a), give, 201);
        String taskId = order.path("workTaskId").asText();
        assertThat(order.path("lines")).hasSize(10);
        assertThat(order.at("/lines/0/earTagCode").asText()).isEqualTo("VN-0001");
        assertThat(order.at("/lines/9/barnId").asText()).isEqualTo(barn.toString());
        assertThat(order.path("careTemplateName").asText()).isEqualTo("Vỗ béo Brahman 90 ngày");
        assertThat(read(a, "/work-tasks/" + taskId).path("title").asText()).isEqualTo("Nhập 10 bò Brahman lai");
        JsonNode spec = read(bao, "/work-task-specs?taskIds=" + taskId).get(0);
        assertThat(spec.path("taskType").asText()).isEqualTo("intake");
        assertThat(spec.path("reviewLevel").asText()).isEqualTo("verify");
        assertThat(spec.path("helperMembershipIds").get(0).asText()).isEqualTo(hung.member().toString());
        assertThat(read(hung, "/work-tasks/" + taskId + "/intake").path("lines")).hasSize(10);

        // Its tags are held for it: not free, not given to another intake; a tag not in the stock is refused too.
        JsonNode issuing = read(a, "/ear-tags?status=ISSUING").path("items");
        assertThat(issuing).hasSize(10);
        assertThat(issuing.at("/0/intakeStep").asText()).isEqualTo("WAITING");
        give.put("earTagCodes", List.of("VN-0001"));
        call(write(post("/intake-orders"), a), give, 409);
        give.put("earTagCodes", List.of("ZZ-0001"));
        call(write(post("/intake-orders"), a), give, 409);
        give.put("earTagCodes", java.util.stream.IntStream.range(0, 51).mapToObj(i -> "T" + i).toList());
        call(write(post("/intake-orders"), a), give, 400);
        give.put("earTagCodes", List.of("VN-0011"));
        call(write(post("/intake-orders"), bao), give, 403);
        // Calling the intake off frees its tags.
        call(write(post("/work-tasks/" + taskId + "/cancel"), a), Map.of("expectedVersion", version(a, taskId), "reason", "Bên bán hoãn"), 200);
        assertThat(read(a, "/ear-tags?status=FREE").path("items")).hasSize(10);
    }

    @Test
    void cowsArrivingWithTheirOwnTagsBringTagsNewToTheFarm() throws Exception {
        Actor a = owner();
        Actor bao = worker(a);
        call(write(post("/ear-tags"), a), Map.of("codes", List.of("VN-0001", "VN-0002")), 200);
        call(write(post("/cattle"), a), Map.of("code", "OLD-1", "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01",
                "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000, "initialWeightKg", 200,
                "initialHealthStatus", "HEALTHY"), 201);
        UUID barn = UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Chuồng A',20,'ACTIVE')", barn, a.farm());
        String at = clock.now().plusMinutes(5).withNano(0).format(LOCAL), until = clock.now().plusHours(2).withNano(0).format(LOCAL);
        var give = new HashMap<String, Object>(Map.of("breed", "Brahman lai", "ageMonths", 14, "barnId", barn,
                "scheduledAt", at, "busyUntil", until, "assignedMembershipId", bao.member()));
        give.put("earTagCodes", List.of("VN-0001"));

        // What one cow costs is each cow's purchase in the lot's profit: always given (0 for cows given free), never below 0.
        call(write(post("/intake-orders"), a), give, 400);
        give.put("pricePerHead", -1);
        call(write(post("/intake-orders"), a), give, 400);
        give.put("pricePerHead", 1_000_000_000_000L);
        call(write(post("/intake-orders"), a), give, 400);
        give.put("pricePerHead", 0);
        String gift = call(write(post("/intake-orders"), a), give, 201).path("workTaskId").asText();
        assertThat(read(a, "/work-tasks/" + gift + "/intake").path("pricePerHead").decimalValue()).isEqualByComparingTo("0");
        call(write(post("/work-tasks/" + gift + "/cancel"), a), Map.of("expectedVersion", version(a, gift), "reason", "Thử giá 0"), 200);
        give.put("pricePerHead", 15_500_000);
        give.remove("earTagCodes");

        // A tag a cow arrives with is new to the farm: not a tag of its stock, nor of a cow it has or had.
        give.put("ownTagCodes", List.of("VN-0002"));
        call(write(post("/intake-orders"), a), give, 409);
        give.put("ownTagCodes", List.of("old-1"));
        call(write(post("/intake-orders"), a), give, 409);
        // Letters, digits and dashes; one number once, whatever its case.
        give.put("ownTagCodes", List.of("A 1"));
        call(write(post("/intake-orders"), a), give, 400);
        give.put("ownTagCodes", List.of("A-1", "a-1"));
        call(write(post("/intake-orders"), a), give, 400);
        // One to fifty cows in all.
        give.put("ownTagCodes", List.of());
        call(write(post("/intake-orders"), a), give, 400);
        give.put("ownTagsUnknown", 51);
        call(write(post("/intake-orders"), a), give, 400);
        give.put("ownTagsUnknown", 49);
        give.put("earTagCodes", List.of("VN-0001", "VN-0002"));
        call(write(post("/intake-orders"), a), give, 400);

        // A tag of the stock, a tag known on its cow and two cows whose tags are read when they arrive.
        give.put("earTagCodes", List.of("VN-0001"));
        give.put("ownTagCodes", List.of("mua-1"));
        give.put("ownTagsUnknown", 2);
        JsonNode order = call(write(post("/intake-orders"), a), give, 201);
        assertThat(order.path("lines")).hasSize(4);
        assertThat(StreamSupport.stream(order.path("lines").spliterator(), false).map(l -> l.path("tagSource").asText()))
                .containsExactly("STOCK", "ON_COW", "ON_COW", "ON_COW");
        assertThat(order.at("/lines/1/earTagCode").asText()).isEqualTo("MUA-1");
        assertThat(order.at("/lines/2/earTagCode").isNull()).isTrue();
        assertThat(read(a, "/work-tasks/" + order.path("workTaskId").asText()).path("title").asText()).isEqualTo("Nhập 4 bò Brahman lai");
        // Only the stock's tag is held in the stock; the cows' own tags stay out of it until the cows join the herd.
        assertThat(read(a, "/ear-tags?status=ISSUING").path("items")).hasSize(1);
        assertThat(StreamSupport.stream(read(a, "/ear-tags").path("items").spliterator(), false).map(t -> t.path("code").asText()))
                .doesNotContain("MUA-1");
        // Another intake cannot bring the same cow's tag.
        give.put("earTagCodes", List.of("VN-0002"));
        give.put("ownTagCodes", List.of("MUA-1"));
        give.put("ownTagsUnknown", 0);
        call(write(post("/intake-orders"), a), give, 409);
    }

    @Test
    void theReceiversSetOpenTagsAndKeepASkinSetACow() throws Exception {
        Actor a = owner();
        Actor bao = worker(a), hung = worker(a);
        call(write(post("/ear-tags"), a), Map.of("codes", List.of("VN-0001", "VN-0002", "VN-0003")), 200);
        call(write(post("/cattle"), a), Map.of("code", "OLD-1", "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01",
                "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000, "initialWeightKg", 200,
                "initialHealthStatus", "HEALTHY"), 201);
        UUID barn = UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Chuồng A',20,'ACTIVE')", barn, a.farm());
        String at = clock.now().withNano(0).format(LOCAL), until = clock.now().plusHours(2).withNano(0).format(LOCAL);
        var give = new HashMap<String, Object>(Map.of("breed", "Brahman lai", "ageMonths", 14, "barnId", barn, "pricePerHead", 15_000_000,
                "scheduledAt", at, "busyUntil", until, "assignedMembershipId", bao.member()));
        give.put("earTagCodes", List.of("VN-0001"));
        give.put("ownTagCodes", List.of("MUA-1"));
        give.put("ownTagsUnknown", 2);
        String taskId = call(write(post("/intake-orders"), a), give, 201).path("workTaskId").asText();
        String line = "/work-tasks/" + taskId + "/intake/lines/";
        start(bao, taskId);

        // Only the cows the owner left to arrive with their own tags get their tags here; the owner's stock tag is fixed.
        call(write(put(line + "0/tag"), bao), Map.of("source", "ON_COW", "code", "X-1"), 409);
        // A number read off the cow is new to the farm and to the intake; a stock tag given to it is a free one.
        call(write(put(line + "2/tag"), bao), Map.of("source", "ON_COW", "code", "old-1"), 409);
        call(write(put(line + "2/tag"), bao), Map.of("source", "ON_COW", "code", "VN-0003"), 409);
        call(write(put(line + "2/tag"), bao), Map.of("source", "ON_COW", "code", "mua-1"), 409);
        call(write(put(line + "2/tag"), bao), Map.of("source", "ON_COW", "code", "A 1"), 400);
        JsonNode typed = call(write(put(line + "2/tag"), bao), Map.of("source", "ON_COW", "code", "mua-2"), 200);
        assertThat(typed.path("earTagCode").asText()).isEqualTo("MUA-2");
        assertThat(typed.path("tagOpen").asBoolean()).isTrue();
        call(write(put(line + "3/tag"), bao), Map.of("source", "STOCK", "code", "VN-0001"), 409);
        JsonNode given = call(write(put(line + "3/tag"), bao), Map.of("source", "STOCK", "code", "VN-0002"), 200);
        assertThat(given.path("tagSource").asText()).isEqualTo("STOCK");
        assertThat(read(a, "/ear-tags?status=ISSUING").path("items")).hasSize(2);
        // A known number typed wrong is put right; someone not on the work cannot.
        call(write(put(line + "1/tag"), hung), Map.of("source", "ON_COW", "code", "MUA-11"), 404);
        call(write(put(line + "1/tag"), bao), Map.of("source", "ON_COW", "code", "MUA-11"), 200);

        // A cow's skin set: a photo of each side and two AI close-ups; plain photos are not metered. A retried photo (same
        // key) is the one kept; each side is photographed once.
        when(vision.diagnose(any(byte[].class), eq("image/png"))).thenReturn(
                new VisionResult(VisionResult.Label.HEALTHY, 93.0, "test-model", "HEALTHY", "-", true, 8.0, "-"));
        String key = UUID.randomUUID().toString();
        String first = photo(bao, line + "0", "LEFT", key, 201).path("id").asText();
        assertThat(photo(bao, line + "0", "LEFT", key, 201).path("id").asText()).isEqualTo(first);
        // Kept at its own key; the temporary copy it was written to is queued for deletion.
        String keptAt = jdbc.queryForObject("select object_key from intake_line_scans where id=?::uuid", String.class, first);
        assertThat(jdbc.queryForObject("select count(*) from diagnosis_image_cleanup_tasks where object_key=?", Long.class,
                keptAt.replace("/diagnoses/", "/diagnosis-previews/"))).isEqualTo(1);
        photo(bao, line + "0", "LEFT", UUID.randomUUID().toString(), 409);
        photo(bao, line + "0", "TOP", UUID.randomUUID().toString(), 400);
        // A close-up the AI reads healthy is a sign of health: never placed. One it suspects is placed after, on a side
        // already photographed, at a spot on it; two close-ups at most.
        JsonNode clear = closeUp(bao, line + "0", 201);
        assertThat(clear.path("kind").asText()).isEqualTo("AI");
        assertThat(clear.path("side").isNull()).isTrue();
        place(bao, line + "0", clear.path("id").asText(), "LEFT", 0.4, 0.3, 409);
        when(vision.diagnose(any(byte[].class), eq("image/png"))).thenReturn(
                new VisionResult(VisionResult.Label.LSD, 81.0, "test-model", "LSD", "-", false, 8.0, "-"));
        JsonNode near = closeUp(bao, line + "0", 201);
        assertThat(near.path("label").asText()).isEqualTo("LSD");
        assertThat(near.path("side").isNull()).isTrue();
        place(bao, line + "0", near.path("id").asText(), "FRONT", 0.5, 0.5, 400);
        place(bao, line + "0", near.path("id").asText(), "LEFT", 1.5, 0.5, 400);
        for (String side : List.of("FRONT", "RIGHT", "REAR")) photo(bao, line + "0", side, UUID.randomUUID().toString(), 201);
        JsonNode placedAt = place(bao, line + "0", near.path("id").asText(), "LEFT", 0.42, 0.31, 200);
        assertThat(placedAt.path("side").asText()).isEqualTo("LEFT");
        assertThat(placedAt.path("pinX").decimalValue()).isEqualByComparingTo("0.42");
        closeUp(bao, line + "0", 409);
        when(vision.diagnose(any(byte[].class), eq("image/png"))).thenReturn(
                new VisionResult(VisionResult.Label.HEALTHY, 93.0, "test-model", "HEALTHY", "-", true, 8.0, "-"));
        assertThat(jdbc.queryForObject("select count(*) from farm_ai_operations where farm_id=? and kind='INTAKE_SCAN'", Long.class, a.farm()))
                .isEqualTo(2);
        JsonNode cow = read(a, "/work-tasks/" + taskId + "/intake").at("/lines/0/scans");
        assertThat(cow).hasSize(6);
        assertThat(cow.get(0).path("kind").asText()).isEqualTo("PHOTO");
        assertThat(cow.get(0).path("angle").asText()).isEqualTo("LEFT");
        assertThat(cow.get(0).path("label").isNull()).isTrue();
        // A side photo holding a close-up stays until the close-up goes.
        call(write(delete(line + "0/scans/" + first), bao), null, 409);
        call(write(delete(line + "0/scans/" + near.path("id").asText()), bao), null, 200);
        call(write(delete(line + "0/scans/" + first), bao), null, 200);
        assertThat(read(a, "/work-tasks/" + taskId + "/intake").at("/lines/0/scans")).hasSize(4);

        // Every cow needs its whole set: a close-up short, or one the AI suspects not placed, holds the work back.
        var well = Map.of("weightKg", 250, "temperature", 38.5, "healthy", true);
        for (int i = 0; i < 3; i++) call(write(put(line + i), bao), well, 200);
        skinSet(bao, line + "0", 1);
        skinSet(bao, line + "2", 0);
        skinSet(bao, line + "1", 1);
        when(vision.diagnose(any(byte[].class), eq("image/png"))).thenReturn(
                new VisionResult(VisionResult.Label.LSD, 64.0, "test-model", "LSD", "-", false, 8.0, "-"));
        String doubt = scan(bao, line + "3").path("id").asText();
        when(vision.diagnose(any(byte[].class), eq("image/png"))).thenReturn(
                new VisionResult(VisionResult.Label.HEALTHY, 93.0, "test-model", "HEALTHY", "-", true, 8.0, "-"));
        scan(bao, line + "3");
        call(write(put(line + "3"), bao), Map.of("weightKg", 250, "temperature", 38.5, "healthy", false), 200);
        call(write(post("/work-tasks/" + taskId + "/hand-in"), bao), null, 400);
        scan(bao, line + "1");
        call(write(post("/work-tasks/" + taskId + "/hand-in"), bao), null, 400);
        place(bao, line + "3", doubt, "REAR", 0.6, 0.4, 200);
        call(write(post("/work-tasks/" + taskId + "/hand-in"), bao), null, 200);
        // Handed in, the set is closed.
        photo(bao, line + "1", "LEFT", UUID.randomUUID().toString(), 409);
        call(write(put(line + "1/tag"), bao), Map.of("source", "ON_COW", "code", "MUA-12"), 409);

        call(write(post("/work-tasks/" + taskId + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        assertThat(jdbc.queryForList("select code from cattle where farm_id=? and code<>'OLD-1' order by code", String.class, a.farm()))
                .containsExactly("MUA-11", "MUA-2", "VN-0001", "VN-0002");
        // A cow in by the intake has the intake's check as its last, the set it came with.
        UUID came = jdbc.queryForObject("select id from cattle where farm_id=? and code='MUA-11'", UUID.class, a.farm());
        JsonNode last = call(as(get("/cattle/" + came + "/last-check"), hung), null, 200);
        assertThat(last.path("source").asText()).isEqualTo("INTAKE");
        assertThat(last.path("shots").findValuesAsText("kind")).startsWith("SIDE", "SIDE", "SIDE", "SIDE").contains("AI");
        assertThat(last.at("/shots/0/imagePath").asText()).startsWith("/intake-scans/");
        assertThat(read(a, "/ear-tags?status=ON_CATTLE").path("items")).hasSize(5);
        assertThat(read(a, "/ear-tags?status=FREE").path("items")).hasSize(1);
    }

    JsonNode photo(Actor who, String line, String angle, String key, int expected) throws Exception {
        var image = skinPhoto(2);
        var r = multipart(line + "/photos").file(image).param("angle", angle);
        r.with(req -> { req.setRemoteAddr(who.farm().toString()); return req; });
        r.header("Authorization", "Bearer " + who.token()).header("X-Farm-Id", who.farm()).header("Idempotency-Key", key);
        return json.readTree(mvc.perform(r).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString()).path("data");
    }

    @Test
    void aSkinSetPhotoHasOneShapeInTheTables() throws Exception {
        Actor a = owner();
        Actor bao = worker(a);
        call(write(post("/ear-tags"), a), Map.of("codes", List.of("VN-0201")), 200);
        UUID barn = UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Chuồng K',20,'ACTIVE')", barn, a.farm());
        String at = clock.now().withNano(0).format(LOCAL), until = clock.now().plusHours(2).withNano(0).format(LOCAL);
        var give = new HashMap<String, Object>(Map.of("breed", "Brahman lai", "earTagCodes", List.of("VN-0201"),
                "barnId", barn, "pricePerHead", 18000000, "scheduledAt", at, "busyUntil", until, "assignedMembershipId", bao.member()));
        give.put("ageMonths", 14);
        String taskId = call(write(post("/intake-orders"), a), give, 201).path("workTaskId").asText();
        UUID line = jdbc.queryForObject("select l.id from intake_order_lines l join intake_orders o on o.id=l.order_id where o.work_task_id=?::uuid",
                UUID.class, taskId);
        // A side photo names its side, once; a close-up names the side it was taken on and where, inside that photo.
        java.util.function.BiConsumer<String, Object[]> put = (cols, vals) -> {
            var args = new ArrayList<Object>(List.of(UUID.randomUUID(), a.farm(), line));
            args.addAll(List.of(vals));
            jdbc.update("insert into intake_line_scans(id,farm_id,line_id,object_key,media_type,taken_at," + cols
                    + ") values (?,?,?,'k','image/jpeg',now()," + "?,".repeat(vals.length - 1) + "?)", args.toArray());
        };
        String AI = "kind," + "predicted_label,confidence,model_version,needs_review,";
        put.accept("kind,angle", new Object[] {"PHOTO", "LEFT"});
        // A close-up the AI suspects: read, then placed; one it reads healthy: never placed.
        put.accept(AI + "side,pin_x,pin_y", new Object[] {"AI", "LSD", 90, "m", false, "LEFT", 0.42, 0.31});
        put.accept("kind," + "predicted_label,confidence,model_version,needs_review", new Object[] {"AI", "LSD", 70, "m", false});
        put.accept("kind," + "predicted_label,confidence,model_version,needs_review", new Object[] {"AI", "HEALTHY", 90, "m", false});
        int[] i = {0};
        for (Runnable wrong : List.<Runnable>of(
                () -> put.accept("kind,angle", new Object[] {"PHOTO", "LEFT"}),
                () -> put.accept("kind", new Object[] {"PHOTO"}),
                () -> put.accept("kind,angle", new Object[] {"PHOTO", "TOP"}),
                () -> put.accept("kind,angle,side", new Object[] {"PHOTO", "RIGHT", "RIGHT"}),
                () -> put.accept(AI + "side", new Object[] {"AI", "LSD", 90, "m", false, "LEFT"}),
                () -> put.accept(AI + "side,pin_x,pin_y", new Object[] {"AI", "LSD", 90, "m", false, "LEFT", 1.2, 0.3}),
                () -> put.accept(AI + "pin_x,pin_y", new Object[] {"AI", "LSD", 90, "m", false, 0.5, 0.5}),
                () -> put.accept(AI + "side,pin_x,pin_y", new Object[] {"AI", "HEALTHY", 90, "m", false, "LEFT", 0.4, 0.3})))
            assertThatThrownBy(wrong::run).as("shape " + i[0]++).isInstanceOf(DataIntegrityViolationException.class);
        // A photo of before sets keeps no side.
        put.accept("kind,framed", new Object[] {"PHOTO", false});
        assertThatThrownBy(() -> put.accept("kind,framed,angle", new Object[] {"PHOTO", false, "REAR"}))
                .isInstanceOf(DataIntegrityViolationException.class);
        // A side photo of readings is waiting (expiring) or sent with its work, never both; a close-up's pin lies on its photo.
        UUID cow = jdbc.queryForObject("select id from cattle where barn_id=?", UUID.class, barnWithCattle(a, null, 1));
        assertThatThrownBy(() -> jdbc.update("""
                insert into reading_side_photos(id,farm_id,cattle_id,angle,object_key,media_type,taken_at,taken_by)
                values (?,?,?,'LEFT','k','image/png',now(),?)""", UUID.randomUUID(), a.farm(), cow, bao.user()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("""
                insert into reading_side_photos(id,farm_id,cattle_id,angle,object_key,media_type,taken_at,taken_by,expires_at,work_task_id)
                values (?,?,?,'LEFT','k','image/png',now(),?,now(),?::uuid)""", UUID.randomUUID(), a.farm(), cow, bao.user(), taskId))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("""
                insert into reading_side_photos(id,farm_id,cattle_id,angle,object_key,media_type,taken_at,taken_by,expires_at)
                values (?,?,?,'TOP','k','image/png',now(),?,now())""", UUID.randomUUID(), a.farm(), cow, bao.user()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void anIntakeCowShowingSignsOfIllnessIsNotHealthy() throws Exception {
        Actor a = owner();
        Actor bao = worker(a);
        call(write(post("/ear-tags"), a), Map.of("codes", List.of("VN-0101", "VN-0102")), 200);
        UUID barn = UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Chuồng H',20,'ACTIVE')", barn, a.farm());
        String at = clock.now().withNano(0).format(LOCAL), until = clock.now().plusHours(2).withNano(0).format(LOCAL);
        var give = new HashMap<String, Object>(Map.of("breed", "Brahman lai", "earTagCodes", List.of("VN-0101", "VN-0102"),
                "barnId", barn, "pricePerHead", 18000000, "scheduledAt", at, "busyUntil", until, "assignedMembershipId", bao.member()));
        give.put("ageMonths", 14);
        String taskId = call(write(post("/intake-orders"), a), give, 201).path("workTaskId").asText();
        start(bao, taskId);
        String line = "/work-tasks/" + taskId + "/intake/lines/";

        // The server judges as the worker types: a fever is a sign of illness.
        JsonNode judged = call(write(post(line + "0/triage"), bao), Map.of("temperature", 39.6), 200);
        assertThat(judged.path("signals").findValuesAsText("key")).containsExactly("FEVER");
        assertThat(call(write(post(line + "0/triage"), bao), Map.of("temperature", 38.6), 200).path("signals")).isEmpty();
        // Khoẻ with a fever is refused; the fever is the condition: not healthy, with no sign ticked.
        call(write(put(line + "0"), bao), Map.of("weightKg", 250, "temperature", 39.6, "healthy", true), 400);
        JsonNode warm = call(write(put(line + "0"), bao), Map.of("weightKg", 250, "temperature", 39.6, "healthy", false), 200);
        assertThat(warm.path("healthy").asText()).isEqualTo("false");
        assertThat(warm.path("signals").findValuesAsText("key")).containsExactly("FEVER");
        // Neither Khoẻ, nor a sign, nor a signal: the condition is missing.
        call(write(put(line + "1"), bao), Map.of("weightKg", 260, "temperature", 38.6, "healthy", false), 400);

        // A cow recorded Khoẻ whose skin the AI then suspects is not recorded any more: its condition is chosen again.
        call(write(put(line + "1"), bao), Map.of("weightKg", 260, "temperature", 38.6, "healthy", true), 200);
        when(vision.diagnose(any(byte[].class), eq("image/png"))).thenReturn(
                new VisionResult(VisionResult.Label.LSD, 88.0, "test-model", "LSD", "-", false, 8.0, "-"));
        String lsd = scan(bao, line + "1").path("id").asText();
        JsonNode cow = read(bao, "/work-tasks/" + taskId + "/intake").at("/lines/1");
        assertThat(cow.path("healthy").isNull()).isTrue();
        assertThat(cow.path("recordedAt").isNull()).isTrue();
        assertThat(cow.path("weightKg").decimalValue()).isEqualByComparingTo("260");
        assertThat(cow.path("signals").findValuesAsText("key")).containsExactly("AI");
        call(write(put(line + "1"), bao), Map.of("weightKg", 260, "temperature", 38.6, "healthy", true), 400);
        call(write(put(line + "1"), bao), Map.of("weightKg", 260, "temperature", 38.6, "healthy", false), 200);
        // That scan taken by mistake goes: nothing shows illness any more, so the condition is chosen again.
        call(write(delete(line + "1/scans/" + lsd), bao), null, 200);
        cow = read(bao, "/work-tasks/" + taskId + "/intake").at("/lines/1");
        assertThat(cow.path("healthy").isNull()).isTrue();
        assertThat(cow.path("signals")).isEmpty();
        // The database holds it too.
        assertThatThrownBy(() -> jdbc.update("""
                update intake_order_lines set healthy=true
                where position=0 and order_id=(select id from intake_orders where work_task_id=?::uuid)""", taskId))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Accepted, the health book says what was seen.
        when(vision.diagnose(any(byte[].class), eq("image/png"))).thenReturn(
                new VisionResult(VisionResult.Label.HEALTHY, 91.0, "test-model", "HEALTHY", "-", true, 8.0, "-"));
        skinSet(bao, line + "0", 0);
        call(write(put(line + "1"), bao), Map.of("weightKg", 260, "temperature", 38.6, "healthy", true), 200);
        skinSet(bao, line + "1", 0);
        call(write(post("/work-tasks/" + taskId + "/hand-in"), bao), null, 200);
        call(write(post("/work-tasks/" + taskId + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        assertThat(jdbc.queryForObject("""
                select h.symptoms from health_records h join cattle c on c.id=h.cattle_id where c.farm_id=? and c.code='VN-0101'""",
                String.class, a.farm())).isEqualTo("Khám lúc nhập: sốt");
        assertThat(jdbc.queryForObject("""
                select h.symptoms from health_records h join cattle c on c.id=h.cattle_id where c.farm_id=? and c.code='VN-0102'""",
                String.class, a.farm())).isEqualTo("Khám lúc nhập: khoẻ");
    }

    @Test
    void anIntakeTooBigForOneBarnFillsMoreEmptyBarnsAsOneLot() throws Exception {
        Actor a = owner();
        Actor bao = worker(a);
        call(write(post("/ear-tags"), a), Map.of("codes", List.of("VN-0001", "VN-0002", "VN-0003")), 200);
        UUID small = UUID.randomUUID(), next = UUID.randomUUID(), spare = UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Chuồng 1',2,'ACTIVE')", small, a.farm());
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Chuồng 2',2,'ACTIVE')", next, a.farm());
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Chuồng 3',2,'ACTIVE')", spare, a.farm());
        String at = clock.now().withNano(0).format(LOCAL), until = clock.now().plusHours(2).withNano(0).format(LOCAL);
        var give = new HashMap<String, Object>(Map.of("breed", "Brahman lai", "earTagCodes", List.of("VN-0001", "VN-0002", "VN-0003"),
                "barnId", small, "pricePerHead", 18000000, "scheduledAt", at, "busyUntil", until, "assignedMembershipId", bao.member(),
                "ageMonths", 14));
        // Three cows do not fit a barn of two; a barn named that takes none of them is refused too.
        call(write(post("/intake-orders"), a), give, 409);
        give.put("moreBarnIds", List.of(next, spare));
        call(write(post("/intake-orders"), a), give, 400);
        give.put("moreBarnIds", List.of(next));
        String taskId = call(write(post("/intake-orders"), a), give, 201).path("workTaskId").asText();
        JsonNode order = read(bao, "/work-tasks/" + taskId + "/intake");
        assertThat(order.path("barnName").asText()).isEqualTo("Chuồng 1, Chuồng 2");
        assertThat(order.at("/lines/1/barnId").asText()).isEqualTo(small.toString());
        assertThat(order.at("/lines/2/barnId").asText()).isEqualTo(next.toString());
        assertThat(order.path("barns").findValuesAsText("id")).contains(small.toString(), next.toString());
        // The second barn is taken by the intake still to come.
        give.put("barnId", next);
        give.put("moreBarnIds", List.of());
        give.put("earTagCodes", List.of());
        give.put("ownTagCodes", List.of("MUA-1"));
        call(write(post("/intake-orders"), a), give, 409);

        when(vision.diagnose(any(byte[].class), eq("image/png"))).thenReturn(
                new VisionResult(VisionResult.Label.HEALTHY, 91.0, "test-model", "HEALTHY", "-", true, 8.0, "-"));
        String line = "/work-tasks/" + taskId + "/intake/lines/";
        start(bao, taskId);
        for (int i = 0; i < 3; i++) {
            // No barn named: each cow stays in the barn the order placed it in.
            call(write(put(line + i), bao), Map.of("weightKg", 250, "temperature", 38.6, "healthy", true), 200);
            skinSet(bao, line + i, 0);
        }
        call(write(post("/work-tasks/" + taskId + "/hand-in"), bao), null, 200);
        // Bảo keeps another lot meanwhile: the new lot is not given to him (one worker, one lot), it waits for the owner.
        String kept = existingLot(jdbc, a.farm(), "Lô Bảo giữ", today().toString()).toString();
        call(write(put("/production-batches/" + kept + "/keepers"), a), keepersBody(bao), 200);
        call(write(post("/work-tasks/" + taskId + "/review"), a), Map.of("decision", "ACCEPT"), 200);

        // Đạt: one lot in both barns, each barn holding that one lot.
        UUID lot = jdbc.queryForObject("select id from production_batches where farm_id=? and barn_id=?", UUID.class, a.farm(), small);
        assertThat(jdbc.queryForList("select barn_id from lot_barns where production_batch_id=?", UUID.class, lot))
                .containsExactlyInAnyOrder(small, next);
        assertThat(jdbc.queryForObject("select count(*) from cattle where production_batch_id=? and barn_id=?", Long.class, lot, small)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from cattle where production_batch_id=? and barn_id=?", Long.class, lot, next)).isEqualTo(1);
        assertThat(read(a, "/production-batches/" + lot).path("barnIds")).hasSize(2);
        assertThat(jdbc.queryForObject("select count(*) from production_batches where farm_id=? and barn_id is not null", Long.class, a.farm()))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from lot_keepers where production_batch_id=?", Long.class, lot)).isZero();
    }

    @Test
    void anIntakeIsRecordedCowByCowScannedAndAcceptedIntoTheHerd() throws Exception {
        Actor a = owner();
        Actor bao = worker(a), hung = worker(a);
        call(write(post("/ear-tags"), a), Map.of("codes", List.of("VN-0001", "VN-0002", "VN-0003")), 200);
        UUID barn = UUID.randomUUID(), sick = UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Chuồng G',20,'ACTIVE')", barn, a.farm());
        jdbc.update("insert into barns(id,farm_id,name,capacity,status,purpose) values (?,?,'Chuồng cách ly',4,'ACTIVE','ISOLATION')", sick, a.farm());
        String method = call(write(post("/care-templates"), a), Map.of("name", "Vỗ béo 90 ngày", "lengthDays", 90, "breed", "Brahman lai",
                "phases", List.of(Map.of("name", "Cả kỳ", "fromDay", 1, "toDay", 90)),
                "tasks", List.of(task("FEED", "Cho ăn", "06:00", 30, 1, 90))), 201).path("id").asText();
        String at = clock.now().withNano(0).format(LOCAL), until = clock.now().plusHours(2).withNano(0).format(LOCAL);
        // Two cows get tags of the stock; the third arrives wearing its own (typed in small letters, kept in capitals).
        var give = new HashMap<String, Object>(Map.of("breed", "Brahman lai", "careTemplateId", method,
                "earTagCodes", List.of("VN-0001", "VN-0002"), "ownTagCodes", List.of("mua-0077"), "barnId", barn, "pricePerHead", 18000000,
                "scheduledAt", at, "busyUntil", until, "assignedMembershipId", bao.member(), "helperMembershipIds", List.of(hung.member())));
        give.put("ageMonths", 14);
        // An isolation barn takes no intake; the cows go into a lot's barn with room for them.
        give.put("barnId", sick);
        call(write(post("/intake-orders"), a), give, 400);
        give.put("barnId", barn);
        String taskId = call(write(post("/intake-orders"), a), give, 201).path("workTaskId").asText();
        JsonNode order = read(bao, "/work-tasks/" + taskId + "/intake");
        assertThat(order.at("/lines/1/tagSource").asText()).isEqualTo("STOCK");
        assertThat(order.at("/lines/2/tagSource").asText()).isEqualTo("ON_COW");
        assertThat(order.at("/lines/2/earTagCode").asText()).isEqualTo("MUA-0077");
        assertThat(order.path("lotId").isNull()).isTrue();
        assertThat(order.path("newLotName").asText()).startsWith("Brahman lai · ");
        assertThat(order.path("barns")).hasSize(2);
        assertThat(order.at("/barns/1/isolation").asBoolean()).isTrue();

        String line = "/work-tasks/" + taskId + "/intake/lines/";
        var well = Map.of("weightKg", 252.5, "temperature", 38.5, "healthy", true);
        call(write(put(line + "0"), bao), well, 409);
        start(bao, taskId);
        call(write(post("/work-tasks/" + taskId + "/hand-in"), bao), null, 400);
        call(write(put(line + "0"), bao), Map.of("weightKg", 252.5, "temperature", 38.5, "healthy", true, "signs", List.of("COUGH")), 400);
        call(write(put(line + "0"), bao), Map.of("weightKg", 252.5, "temperature", 38.5, "healthy", false), 400);
        call(write(put(line + "0"), bao), Map.of("weightKg", 252.5, "temperature", 38.5, "healthy", true, "barnId", UUID.randomUUID()), 400);
        call(write(put(line + "0"), a), well, 404);
        JsonNode first = call(write(put(line + "0"), bao), well, 200);
        assertThat(first.path("barnName").asText()).isEqualTo("Chuồng G");
        // The cow not well goes to isolation at once, with a sign the farm's list lacks.
        JsonNode second = call(write(put(line + "1"), hung), Map.of("weightKg", 227, "temperature", 39.8, "healthy", false,
                "signs", List.of("COUGH", "SKIN_NODULES"), "otherSigns", List.of("Sưng mí mắt"), "barnId", sick), 200);
        assertThat(second.path("isolation").asBoolean()).isTrue();
        assertThat(second.path("otherSigns").get(0).asText()).isEqualTo("Sưng mí mắt");
        call(write(put(line + "2"), bao), Map.of("weightKg", 248, "temperature", 38.6, "healthy", true), 200);
        // The database holds the rule too: a cow is never both healthy and showing signs, nor not healthy with no sign
        // and no sign of illness seen (the fever of the cow at position 1 is one).
        assertThatThrownBy(() -> jdbc.update("""
                update intake_order_lines set signs='["COUGH"]'::jsonb
                where position=0 and order_id=(select id from intake_orders where work_task_id=?::uuid)""", String.valueOf(taskId)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("""
                update intake_order_lines set signs='[]'::jsonb, other_signs='[]'::jsonb, signals='[]'::jsonb
                where position=1 and order_id=(select id from intake_orders where work_task_id=?::uuid)""", String.valueOf(taskId)))
                .isInstanceOf(DataIntegrityViolationException.class);
        // Only the stock's tags are in the stock; the one the cow came with joins it when the cows join the herd.
        assertThat(read(a, "/ear-tags?status=ISSUING").path("items")).hasSize(2);
        assertThat(read(a, "/ear-tags?status=ISSUING").at("/items/0/intakeStep").asText()).isEqualTo("RECORDED");
        // Every cow needs its skin scanned before the work is handed in.
        call(write(post("/work-tasks/" + taskId + "/hand-in"), bao), null, 400);
        when(vision.diagnose(any(byte[].class), eq("image/png"))).thenReturn(
                new VisionResult(VisionResult.Label.HEALTHY, 94.0, "test-model", "HEALTHY", "-", true, 8.0, "-"));
        String kept = scan(bao, line + "0").path("id").asText();
        String extra = scan(bao, line + "0").path("id").asText();
        call(write(delete(line + "0/scans/" + extra), bao), null, 200);
        when(vision.diagnose(any(byte[].class), eq("image/png"))).thenReturn(
                new VisionResult(VisionResult.Label.LSD, 88.0, "test-model", "LSD", "-", false, 8.0, "-"));
        JsonNode suspect = scan(hung, line + "1");
        assertThat(suspect.path("label").asText()).isEqualTo("LSD");
        when(vision.diagnose(any(byte[].class), eq("image/png"))).thenReturn(
                new VisionResult(VisionResult.Label.HEALTHY, 91.0, "test-model", "HEALTHY", "-", true, 8.0, "-"));
        scan(bao, line + "2");
        // Each scan is taken from the farm's vision allowance, like a diagnosis.
        assertThat(jdbc.queryForObject("select count(*) from farm_ai_operations where farm_id=? and kind='INTAKE_SCAN' and state='SUCCEEDED'",
                Long.class, a.farm())).isEqualTo(4);
        // The owner puts the sign the worker typed on the farm's list: that cow now shows it as a sign to pick.
        call(write(post("/health-signs"), bao), Map.of("label", "Sưng mí mắt", "contagious", false, "intakeTaskId", taskId), 403);
        JsonNode added = call(write(post("/health-signs"), a), Map.of("label", "Sưng mí mắt", "contagious", false, "intakeTaskId", taskId), 200);
        assertThat(added.path("code").asText()).startsWith("F_");
        assertThat(StreamSupport.stream(read(bao, "/health-signs").spliterator(), false).map(n -> n.path("label").asText()))
                .contains("Sưng mí mắt", "Ho, chảy nước mũi");
        JsonNode lines = read(a, "/work-tasks/" + taskId + "/intake").path("lines");
        assertThat(lines.at("/1/otherSigns")).isEmpty();
        assertThat(StreamSupport.stream(lines.at("/1/signs").spliterator(), false).map(JsonNode::asText)).contains(added.path("code").asText());
        assertThat(lines.at("/0/scans")).hasSize(5);
        assertThat(StreamSupport.stream(lines.at("/0/scans").spliterator(), false).filter(n -> n.path("kind").asText().equals("AI"))
                .map(n -> n.path("id").asText())).containsExactly(kept);
        // Its photo comes whole or as a thumbnail of a known edge.
        mvc.perform(get("/intake-scans/" + kept + "/image").param("w", "999").header("Authorization", "Bearer " + a.token())
                .header("X-Farm-Id", a.farm())).andExpect(status().isBadRequest());
        assertThat(lines.at("/1/scans/4/confidence").asDouble()).isEqualTo(88.0);

        for (int i = 0; i < 3; i++) skinSet(bao, line + i, 1);
        call(write(post("/work-tasks/" + taskId + "/hand-in"), bao), null, 400);
        place(hung, line + "1", suspect.path("id").asText(), "RIGHT", 0.55, 0.45, 200);
        call(write(post("/work-tasks/" + taskId + "/hand-in"), bao), null, 200);
        assertThat(read(a, "/ear-tags?status=ISSUING").at("/items/0/intakeStep").asText()).isEqualTo("REVIEW");
        call(write(put(line + "0"), bao), well, 409);
        // Không đạt: the work goes back to them as it was handed in; they fix it and hand it in again.
        call(write(post("/work-tasks/" + taskId + "/review"), a), Map.of("decision", "RETURN", "note", "VN-0002 chụp lại da"), 200);
        assertThat(read(a, "/ear-tags?status=ISSUING").at("/items/0/intakeStep").asText()).isEqualTo("RECORDED");
        call(write(delete(line + "1/scans/" + suspect.path("id").asText()), hung), null, 200);
        scan(hung, line + "1");
        call(write(post("/work-tasks/" + taskId + "/hand-in"), bao), null, 200);
        assertThat(jdbc.queryForObject("select count(*) from cattle where farm_id=?", Long.class, a.farm())).isZero();

        // Both keepers are busy at tomorrow's feeding: that item is left for the owner, with nothing of it left behind.
        String tomorrow = today().plusDays(1).toString();
        for (Actor who : List.of(bao, hung))
            call(write(post("/work-tasks"), a), Map.of("title", "Việc khác", "scheduledAt", tomorrow + "T05:30:00",
                    "dueAt", tomorrow + "T07:00:00", "busyUntil", tomorrow + "T07:00:00", "priority", "NORMAL",
                    "assignedMembershipId", who.member()), 201);
        // Đạt: the cows join the herd, the empty barn's new lot starts on the method, kept by the two of them.
        call(write(post("/work-tasks/" + taskId + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        var lot = jdbc.queryForMap("select id, name from production_batches where farm_id=? and barn_id=?", a.farm(), barn);
        assertThat((String) lot.get("name")).startsWith("Brahman lai · ");
        assertThat(jdbc.queryForObject("select count(*) from cattle where farm_id=? and production_batch_id=?", Long.class, a.farm(), lot.get("id")))
                .isEqualTo(3);
        assertThat(jdbc.queryForObject("select barn_id from cattle where farm_id=? and code='VN-0002'", UUID.class, a.farm())).isEqualTo(sick);
        assertThat(jdbc.queryForObject("select count(*) from health_cases where farm_id=?", Long.class, a.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from health_records where farm_id=?", Long.class, a.farm())).isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from lot_keepers where farm_id=? and production_batch_id=?", Long.class, a.farm(), lot.get("id")))
                .isEqualTo(2);
        // The new lot's plan is handed out to its keepers right after (outside the acceptance): every task it gives has its
        // spec, tied to its plan item; none is left bare.
        assertThat(planTasks((UUID) lot.get("id"))).isPositive();
        assertThat(jdbc.queryForObject("""
                select count(*) from work_tasks t where t.farm_id=? and t.status='PLANNED' and t.description like ?
                  and not exists (select 1 from work_task_specs s where s.farm_id=t.farm_id and s.work_task_id=t.id)""",
                Long.class, a.farm(), lot.get("name") + "%")).isZero();
        // Tomorrow's feeding, both keepers busy then, stays for the owner: not handed out.
        assertThat(jdbc.queryForObject("select count(*) from work_task_specs where production_batch_id=? and plan_date=?",
                Long.class, lot.get("id"), today().plusDays(1))).isZero();
        assertThat(read(a, "/ear-tags?status=ON_CATTLE").path("items")).hasSize(3);
        assertThat(jdbc.queryForObject("select count(*) from cattle where farm_id=? and code='MUA-0077'", Long.class, a.farm())).isEqualTo(1);
        // Each cow's purchase is the order's price, booked once as its intake expense; the lot's profit reads the purchase.
        assertThat(jdbc.queryForList("select i.purchase_price from cattle_intake_records i where i.farm_id=?", java.math.BigDecimal.class, a.farm()))
                .hasSize(3).allSatisfy(p -> assertThat(p).isEqualByComparingTo("18000000"));
        assertThat(jdbc.queryForObject("select count(*) from expense_records where farm_id=? and source_type='INTAKE' and status='ACTIVE' and amount=18000000",
                Long.class, a.farm())).isEqualTo(3);
        UUID cow = jdbc.queryForObject("select id from cattle where farm_id=? and code='VN-0001'", UUID.class, a.farm());
        JsonNode record = read(a, "/cattle/" + cow + "/intake-record");
        assertThat(record.path("weightKg").asDouble()).isEqualTo(252.5);
        assertThat(record.path("scans")).hasSize(6);
        assertThat(record.path("barnName").asText()).isEqualTo("Chuồng G");
        // The cow's log tells its intake once, as the worker recorded it: when, by whom, what was seen, where it went,
        // where it came from and what it cost, with the intake's photos; no "report" of the intake check, no lot line apart.
        JsonNode log = read(a, "/cattle/" + cow + "/log");
        var intakeLines = StreamSupport.stream(log.spliterator(), false).filter(e -> e.path("kind").asText().equals("INTAKE")).toList();
        assertThat(intakeLines).hasSize(1);
        JsonNode came = intakeLines.get(0);
        assertThat(came.path("at").asText()).startsWith(jdbc.queryForObject(
                "select to_char(recorded_at, 'YYYY-MM-DD\"T\"HH24:MI:SS') from intake_order_lines where cattle_id=?", String.class, cow));
        assertThat(came.path("title").asText()).isEqualTo("Nhập trại · Chuồng G");
        assertThat(came.path("detail").asText()).startsWith("252,5 kg · 38,5 °C · Khoẻ · vào lô Brahman lai · ")
                .endsWith(" · giá mua 18.000.000đ");
        assertThat(came.path("by").asText()).isNotBlank();
        assertThat(came.path("taskId").asText()).isEqualTo(taskId);
        assertThat(StreamSupport.stream(log.spliterator(), false).map(e -> e.path("kind").asText())).doesNotContain("REPORT", "JOIN");
        // Weighed at its intake: the barn's card shows the intake weight as weighed when the worker recorded the cow.
        UUID barnOf = jdbc.queryForObject("select barn_id from cattle where id=?", UUID.class, cow);
        JsonNode card = StreamSupport.stream(read(a, "/barns/" + barnOf + "/slots").path("cattle").spliterator(), false)
                .filter(c -> c.path("id").asText().equals(cow.toString())).findFirst().orElseThrow();
        assertThat(card.path("latestWeightKg").decimalValue()).isEqualByComparingTo("252.5");
        assertThat(card.path("lastWeighedAt").asText()).isEqualTo(jdbc.queryForObject(
                "select to_char(recorded_at, 'YYYY-MM-DD\"T\"HH24:MI:SS') from intake_order_lines where cattle_id=?", String.class, cow));
    }

    /** The side photos a cow is missing ({@code line} is ".../work-tasks/{task}/intake/lines/{position}"). */
    void sides(Actor who, String line) throws Exception {
        String[] parts = line.split("/");
        var have = jdbc.queryForList("""
                select s.angle from intake_line_scans s join intake_order_lines l on l.id=s.line_id join intake_orders o on o.id=l.order_id
                where o.work_task_id=?::uuid and l.position=? and s.angle is not null""", String.class, parts[2], Integer.parseInt(parts[parts.length - 1]));
        for (String side : List.of("LEFT", "FRONT", "RIGHT", "REAR"))
            if (!have.contains(side)) photo(who, line, side, UUID.randomUUID().toString(), 201);
    }

    /** The cow's set made whole: its sides, and close-ups up to two (it has {@code have}). */
    void skinSet(Actor who, String line, int have) throws Exception {
        sides(who, line);
        for (int i = have; i < 2; i++) scan(who, line);
    }

    /** An AI close-up, the sides photographed first. */
    JsonNode scan(Actor who, String line) throws Exception {
        sides(who, line);
        return closeUp(who, line, 201);
    }

    /** Where a close-up the AI suspects was taken. */
    JsonNode place(Actor who, String line, String scan, String side, double x, double y, int expected) throws Exception {
        return call(write(put(line + "/scans/" + scan + "/place"), who), Map.of("side", side, "pinX", x, "pinY", y), expected);
    }

    JsonNode closeUp(Actor who, String line, int expected) throws Exception {
        var image = skinPhoto(1);
        var r = multipart(line + "/scans").file(image);
        r.with(req -> { req.setRemoteAddr(who.farm().toString()); return req; });
        r.header("Authorization", "Bearer " + who.token()).header("X-Farm-Id", who.farm()).header("Idempotency-Key", UUID.randomUUID());
        return json.readTree(mvc.perform(r).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString()).path("data");
    }

    long planTasks(UUID lot) {
        return jdbc.queryForObject("select count(*) from work_task_specs where production_batch_id=?", Long.class, lot);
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
        assertThat(spec.path("evidence").findValuesAsText("kind")).containsExactly("cam", "trough", "num", "cam");
        // Its plan day: left undone, it is missed on that day, not moved to another.
        assertThat(spec.path("planDate").asText()).isEqualTo(today().toString());
        assertThat(read(a, "/care-plans/day?date=" + today()).path("items").get(0).path("workTaskId").asText()).isEqualTo(task);
        // Keep the same worker and evidence, but never overlap today's 06:00 feeding slot.
        String own = taskAt(a, mai, "other", today().plusDays(1).atTime(10, 0));
        call(write(put("/work-tasks/" + own + "/spec"), a), Map.of("taskType", "other", "evidence", FIX_STEPS), 200);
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
        String lot = existingLot(jdbc, a.farm(), "Lô T11", today().toString()).toString();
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

        // A feeding: the trough is Còn or Hết, the bags a number.
        call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 2, "value", "nhiều"))), 400);
        call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 1, "value", "HALF"))), 400);
        call(write(post("/work-tasks/" + task + "/evidence"), other), Map.of("items", List.of(Map.of("index", 2, "value", 16.5))), 404);
        call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 1, "value", "EMPTY"))), 200);
        JsonNode spec = call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 2, "value", 16.5))), 200);
        assertThat(spec.path("submitted").findValuesAsText("value")).contains("EMPTY");
        assertThat(spec.path("submittedBy").asText()).isEqualTo(mai.user().toString());
        assertThat(spec.path("requiredDone").asInt()).isEqualTo(2);
        assertThat(spec.path("requiredTotal").asInt()).isEqualTo(4);
    }

    @Test
    void theOwnerSetsTheTypeOfAnyTask() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        String task = call(write(post("/work-tasks"), a), Map.of("title", "Sửa máy bơm", "scheduledAt", "2090-01-02T08:00:00",
                "dueAt", "2090-01-02T09:00:00", "priority", "NORMAL", "assignedMembershipId", mai.member(), "busyUntil", "2090-01-02T09:00:00"), 201)
                .path("id").asText();
        JsonNode spec = call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", "other", "evidence", FIX_STEPS), 200);
        assertThat(spec.path("reviewLevel").asText()).isEqualTo("light");
        assertThat(spec.path("evidence").findValuesAsText("kind")).containsExactly("cam", "ok");
        call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", "nope"), 400);
        // Sửa chữa is no kind of its own any more: it is Việc khác with the owner's steps.
        call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", "repair"), 400);
        call(write(put("/work-tasks/" + task + "/spec"), mai), Map.of("taskType", "other", "evidence", FIX_STEPS), 403);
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
        // The owner's own evidence for this one: the tick only (the catalogue's takes the trough's photo first).
        call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", "water",
                "evidence", List.of(Map.of("kind", "ok", "label", "Máng sạch, đủ nước", "optional", false))), 200);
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

    String repairFor(Actor a, Actor who) throws Exception { return fixFor(a, who); }

    /** Sửa chữa as it is now: Việc khác with the owner's two steps (the photo, then the tick). */
    static final List<Map<String, Object>> FIX_STEPS = List.of(Map.of("kind", "cam", "label", "Ảnh trước, sau", "optional", false), Map.of("kind", "ok", "label", "Đã thử, chạy bình thường", "optional", false));

    String fixFor(Actor a, Actor who) throws Exception {
        String task = taskFor(a, who, "other");
        call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", "other", "evidence", FIX_STEPS), 200);
        return task;
    }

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

    static List<String> subjectOf(JsonNode tax, String subject) {
        return StreamSupport.stream(tax.path("types").spliterator(), false).filter(t -> t.path("subject").asText().equals(subject))
                .map(t -> t.path("key").asText()).toList();
    }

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

        // Handed in: the cow's dose is the catch-up's own, marked as such (the sale's withdrawal check reads it).
        UUID shot = UUID.fromString(task);
        jdbc.update("update work_task_specs set evidence='[]'::jsonb where work_task_id=?", shot);
        jdbc.update("update work_tasks set scheduled_at=?, due_at=? where id=?", clock.now().minusHours(1).withNano(0),
                clock.now().plusHours(1).withNano(0), shot);
        start(mai, task);
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), Map.of(), 200);
        var doses = jdbc.queryForList("select cattle_id::text as cow, source from medication_doses where work_task_id=?", shot);
        assertThat(doses).hasSize(1);
        assertThat(doses.get(0).get("cow")).isEqualTo(sick);
        assertThat(doses.get(0).get("source")).isEqualTo("CATCH_UP");
    }

    @Test
    void aHandedInVaccineRecordsOneDosePerCowWithTheDrugsWithdrawalDays() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        String med = call(write(post("/medications"), a), Map.of("name", "Ivermectin 1%", "dosageForm", "Tiêm", "unit", "ml",
                "basicInstructions", "Tiêm dưới da", "withdrawalPeriodDays", 28, "referencePrice", 1000), 201).path("id").asText();
        var vacc = new HashMap<String, Object>(task("VACCINE", "Tẩy giun", "08:00", 30, 1, 1));
        vacc.put("type", "deworm");
        vacc.put("medicationId", med);
        vacc.put("quantity", 5);
        vacc.put("unit", "ml/con");
        vacc.put("evidence", List.of(Map.of("kind", "doc", "label", "Liều", "optional", false)));
        String template = call(write(post("/care-templates"), a), Map.of("name", "Tẩy giun 10 ngày", "lengthDays", 10,
                "phases", List.of(Map.of("name", "Cả kỳ", "fromDay", 1, "toDay", 10)), "tasks", List.of(vacc)), 201).path("id").asText();
        String lot = existingLot(jdbc, a.farm(), "Lô TG", today().toString()).toString();
        call(write(put("/production-batches/" + lot + "/care-plan"), a), Map.of("templateId", template, "startDate", today().toString()), 200);
        barnWithCattle(a, UUID.fromString(lot), 3);
        JsonNode item = type(read(a, "/care-plans/day?date=" + today()).path("items"), "deworm");
        String task = call(write(post("/care-plans/day/assign"), a), Map.of("productionBatchId", lot, "date", today().toString(),
                "slot", item.path("slot").asText(), "membershipId", mai.member()), 200).path("workTaskId").asText();
        // Due an hour ago, whatever the time the suite runs: a worker opens reviewed work from 30 minutes before its time.
        jdbc.update("update work_tasks set scheduled_at=?, due_at=? where id=?", clock.now().minusHours(1).withNano(0), clock.now().plusHours(1).withNano(0), UUID.fromString(task));
        start(mai, task);
        call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 0, "value", "5 ml/con"))), 200);
        assertThat(jdbc.queryForObject("select count(*) from medication_doses where work_task_id=?", Integer.class, UUID.fromString(task))).isZero();

        call(write(post("/work-tasks/" + task + "/hand-in"), mai), Map.of(), 200);

        // Every cow of the lot got it when the work was handed in, before the owner looks: the sale check sees it at once.
        var doses = jdbc.queryForList("select cattle_id, source, medication_name, withdrawal_period_days, given_at from medication_doses where work_task_id=?",
                UUID.fromString(task));
        assertThat(doses).hasSize(3);
        assertThat(doses).allSatisfy(d -> {
            assertThat(d.get("source")).isEqualTo("DEWORM");
            assertThat(d.get("medication_name")).isEqualTo("Ivermectin 1%");
            assertThat(d.get("withdrawal_period_days")).isEqualTo(28);
            assertThat(d.get("given_at")).isNotNull();
        });
        // A second press changes nothing; the catalog changed later does not change what was given.
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), Map.of(), 200);
        jdbc.update("update medications set withdrawal_period_days=7 where id=?", UUID.fromString(med));
        assertThat(jdbc.queryForList("select withdrawal_period_days from medication_doses where work_task_id=?", Integer.class, UUID.fromString(task)))
                .containsOnly(28);

        // Returned and handed in again: the cows keep the time they were first given it.
        LocalDateTime given = clock.now().minusHours(2).withNano(0);
        jdbc.update("update medication_doses set given_at=? where work_task_id=?", given, UUID.fromString(task));
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "RETURN", "note", "Ghi lại liều"), 200);
        call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 0, "value", "5 ml/con"))), 200);
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), Map.of(), 200);
        assertThat(jdbc.queryForList("select given_at from medication_doses where work_task_id=?", LocalDateTime.class, UUID.fromString(task)))
                .hasSize(3).containsOnly(given);
    }

    @Test
    void cowsSkippedOnAVaccineGetNoDoseAndAListAllSkippedGivesNone() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), lan = worker(a);
        String med = call(write(post("/medications"), a), Map.of("name", "Vắc-xin LMLM", "dosageForm", "Tiêm", "unit", "liều",
                "basicInstructions", "Tiêm bắp", "withdrawalPeriodDays", 21, "referencePrice", 1000), 201).path("id").asText();
        UUID barn = barnWithCattle(a, null, 3);
        List<String> cows = jdbc.queryForList("select id::text from cattle where barn_id=? order by code", String.class, barn);
        var spec = Map.of("taskType", "vacc", "medicationId", med, "evidence", List.of());

        // One cow of three skipped (sick): the two others get the dose, it does not.
        String task = fixFor(a, mai);
        call(write(put("/work-tasks/" + task + "/spec"), a), spec, 200);
        call(write(put("/work-tasks/" + task + "/targets"), a), Map.of("cattleIds", cows), 200);
        start(mai, task);
        call(write(post("/work-tasks/" + task + "/targets/" + cows.get(2)), mai), Map.of("skipped", "SICK"), 200);
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), Map.of(), 200);
        assertThat(jdbc.queryForList("select cattle_id::text from medication_doses where work_task_id=?", String.class, UUID.fromString(task)))
                .containsExactlyInAnyOrder(cows.get(0), cows.get(1));

        // A lot's vaccine whose listed cows were all skipped: no dose at all, never the whole lot instead.
        UUID lot = lotWithPlan(a, today());
        jdbc.update("update cattle set production_batch_id=? where id in (?::uuid, ?::uuid)", lot, cows.get(0), cows.get(1));
        JsonNode item = type(read(a, "/care-plans/day?date=" + today()).path("items"), "vacc");
        String none = call(write(post("/care-plans/day/assign"), a), Map.of("productionBatchId", lot, "date", today().toString(),
                "slot", item.path("slot").asText(), "membershipId", lan.member()), 200).path("workTaskId").asText();
        jdbc.update("update work_task_specs set evidence='[]'::jsonb where work_task_id=?", UUID.fromString(none));
        jdbc.update("update work_tasks set scheduled_at=?, due_at=? where id=?", clock.now().minusHours(1).withNano(0),
                clock.now().plusHours(1).withNano(0), UUID.fromString(none));
        // A lot's vaccine lists no cow by itself (it is for the lot); the owner names the two to do.
        List<String> listed = cows.subList(0, 2);
        call(write(put("/work-tasks/" + none + "/targets"), a), Map.of("cattleIds", listed), 200);
        start(lan, none);
        for (String cow : listed)
            call(write(post("/work-tasks/" + none + "/targets/" + cow), lan), Map.of("skipped", "NOT_FOUND"), 200);
        call(write(post("/work-tasks/" + none + "/hand-in"), lan), Map.of(), 200);
        assertThat(jdbc.queryForObject("select count(*) from medication_doses where work_task_id=?", Integer.class, UUID.fromString(none))).isZero();
    }

    @Test
    void aLotVaccineWithNoDrugNamedRecordsADoseOfUnknownWithdrawal() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID lot = lotWithPlan(a, today());
        barnWithCattle(a, lot, 2);
        JsonNode item = type(read(a, "/care-plans/day?date=" + today()).path("items"), "vacc");
        String task = call(write(post("/care-plans/day/assign"), a), Map.of("productionBatchId", lot, "date", today().toString(),
                "slot", item.path("slot").asText(), "membershipId", mai.member()), 200).path("workTaskId").asText();
        jdbc.update("update work_task_specs set evidence='[]'::jsonb where work_task_id=?", UUID.fromString(task));
        jdbc.update("update work_tasks set scheduled_at=?, due_at=? where id=?", clock.now().minusHours(1).withNano(0), clock.now().plusHours(1).withNano(0), UUID.fromString(task));
        start(mai, task);
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), Map.of(), 200);

        var doses = jdbc.queryForList("select source, medication_id, medication_name, withdrawal_period_days from medication_doses where work_task_id=?",
                UUID.fromString(task));
        assertThat(doses).hasSize(2);
        assertThat(doses).allSatisfy(d -> {
            assertThat(d.get("source")).isEqualTo("VACCINE");
            assertThat(d.get("medication_id")).isNull();
            assertThat(d.get("medication_name")).isEqualTo("Tiêm tụ huyết trùng");
            assertThat(d.get("withdrawal_period_days")).isNull();
        });
    }

    @Test
    void aOneOffVaccineNamesItsDrugAndTheDoseCarriesIt() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        String med = call(write(post("/medications"), a), Map.of("name", "Vắc-xin LMLM", "dosageForm", "Tiêm", "unit", "liều",
                "basicInstructions", "Tiêm bắp", "withdrawalPeriodDays", 21, "referencePrice", 1000), 201).path("id").asText();
        UUID barn = barnWithCattle(a, null, 2);
        List<String> cows = jdbc.queryForList("select id::text from cattle where barn_id=? order by code", String.class, barn);
        String task = fixFor(a, mai);
        // Only Tiêm phòng / Tẩy giun name a drug, and only one of the farm's in use.
        call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", "other", "medicationId", med), 400);
        call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", "vacc", "medicationId", UUID.randomUUID()), 400);
        JsonNode spec = call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", "vacc", "medicationId", med,
                "evidence", List.of(Map.of("kind", "doc", "label", "Số lô thuốc", "optional", false))), 200);
        assertThat(spec.path("medicationId").asText()).isEqualTo(med);
        assertThat(read(mai, "/work-task-specs?taskIds=" + task).get(0).path("medicationId").asText()).isEqualTo(med);
        call(write(put("/work-tasks/" + task + "/targets"), a), Map.of("cattleIds", cows), 200);
        start(mai, task);
        call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 0, "value", "LOT-7"))), 200);
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), Map.of(), 200);

        assertThat(jdbc.queryForList("select medication_name || ':' || withdrawal_period_days from medication_doses where work_task_id=?",
                String.class, UUID.fromString(task))).containsExactly("Vắc-xin LMLM:21", "Vắc-xin LMLM:21");
    }

    @Test
    void anEndedLotGetsNoMoreDayWork() throws Exception {
        Actor a = owner();
        UUID lot = lotWithPlan(a, today());
        barnWithCattle(a, lot, 2);
        assertThat(read(a, "/care-plans/day?date=" + today()).path("items").findValuesAsText("productionBatchId"))
                .contains(lot.toString());
        // Sold out: its plan stays as history, but no day of it is work any more.
        jdbc.update("update production_batches set status='COMPLETED' where id=?", lot);
        assertThat(read(a, "/care-plans/day?date=" + today()).path("items").findValuesAsText("productionBatchId"))
                .doesNotContain(lot.toString());
    }

    @Test
    void sellingALotsCowsRedoesThenCallsOffItsHandedOutWork() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID lot = lotWithPlan(a, today());
        barnWithCattle(a, lot, 2);
        List<String> cows = jdbc.queryForList("select id::text from cattle where production_batch_id=? order by code", String.class, lot);
        // The cows' lot history says they are in the lot (a sale closes it).
        jdbc.update("update cattle_batch_memberships set production_batch_id=? where production_batch_id is null and effective_to is null "
                + "and cattle_id in (?::uuid, ?::uuid)", lot, cows.get(0), cows.get(1));
        call(write(put("/production-batches/" + lot + "/keepers"), a),
                Map.of("membershipIds", List.of(mai.member()), "fromDate", today().toString()), 200);
        LocalDate tomorrow = today().plusDays(1);
        assertThat(lotWork(lot, tomorrow, "PLANNED")).isNotEmpty().allMatch(d -> d.contains("2 con"));
        List<UUID> before = jdbc.queryForList("select w.id from work_tasks w join work_task_specs s on s.work_task_id=w.id "
                + "where s.production_batch_id=? and s.plan_date=? and w.status='PLANNED'", UUID.class, lot, tomorrow);

        // One of the two sold: tomorrow's work is given again for the cow left (the old one called off).
        sell(a, cows.get(0));
        assertThat(lotWork(lot, tomorrow, "PLANNED")).isNotEmpty().allMatch(d -> d.contains("1 con"));
        for (UUID old : before)
            assertThat(jdbc.queryForObject("select status from work_tasks where id=?", String.class, old)).isEqualTo("CANCELLED");

        // The last one sold: the lot ends and its work not started is called off.
        sell(a, cows.get(1));
        assertThat(jdbc.queryForObject("select status from production_batches where id=?", String.class, lot)).isEqualTo("COMPLETED");
        assertThat(lotWork(lot, tomorrow, "PLANNED")).isEmpty();
        assertThat(jdbc.queryForObject("""
                select count(*) from work_tasks w join work_task_specs s on s.work_task_id=w.id
                where s.production_batch_id=? and w.status in ('PLANNED','IN_PROGRESS')""", Integer.class, lot)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from worker_points where farm_id=?", Integer.class, a.farm())).isZero();
    }

    /** The descriptions of a lot's plan work on a day, in one status. */
    List<String> lotWork(UUID lot, LocalDate date, String status) {
        return jdbc.queryForList("""
                select coalesce(w.description, '') from work_tasks w join work_task_specs s on s.work_task_id=w.id
                where s.production_batch_id=? and s.plan_date=? and w.status=?""", String.class, lot, date, status);
    }

    /** Sells one cow now, 300 kg at 85 000 đ/kg. */
    void sell(Actor a, String cow) throws Exception {
        String preview = call(write(post("/sale-transactions/preview"), a), Map.of("soldAt", clock.now().minusMinutes(1).withNano(0).toString(),
                "items", List.of(Map.of("cattleId", cow, "actualWeightKg", 300, "pricePerKg", 85000))), 201).path("id").asText();
        call(write(post("/sale-transactions/confirm"), a), Map.of("previewId", preview), 201);
    }

    @Test
    void aLotPastItsMethodKeepsItsDailyCareOnly() throws Exception {
        Actor a = owner();
        // A 10-day method started 11 days ago: today is day 12, two days past its end, and the lot still has cows.
        LocalDate start = today().minusDays(11);
        var tasks = List.of(task("FEED", "Cho ăn · khẩu phần A", "06:00", 30, 1, 10),
                task("CARE", "Kiểm tra đàn", "16:30", 30, 1, 10),
                task("VACCINE", "Tiêm tụ huyết trùng", "15:30", 40, 10, 10));
        String template = call(write(post("/care-templates"), a), Map.of("name", "Vỗ béo 10 ngày", "lengthDays", 10,
                "phases", List.of(Map.of("name", "Cả kỳ", "fromDay", 1, "toDay", 10)), "tasks", tasks), 201).path("id").asText();
        String lot = existingLot(jdbc, a.farm(), "Lô QH", start.toString()).toString();
        call(write(put("/production-batches/" + lot + "/care-plan"), a), Map.of("templateId", template, "startDate", start.toString()), 200);
        barnWithCattle(a, UUID.fromString(lot), 2);

        // Quá hạn phương pháp: the last day's daily care goes on (feeding), not its checks, vaccines or marks.
        var mine = StreamSupport.stream(read(a, "/care-plans/day?date=" + today()).path("items").spliterator(), false)
                .filter(i -> i.path("productionBatchId").asText().equals(lot)).toList();
        assertThat(mine).extracting(i -> i.path("taskType").asText()).containsExactly("feed");
        assertThat(mine.get(0).path("day").asInt()).isEqualTo(12);
        assertThat(mine.get(0).path("phase").asText()).isEqualTo("Quá hạn phương pháp");
    }

    // ---------------------------------------------------------------- Bán bò · Cân & giao bò

    /** A sale ticket of a lot's cows, its Cân & giao bò handed to the keeper. */
    record SaleRunOf(String plan, String task, List<UUID> cows, UUID lot) { }

    SaleRunOf saleRun(Actor a, Actor keeper, int heads, LocalDateTime pickup) throws Exception {
        UUID lot = existingLot(jdbc, a.farm(), "Lô bán " + UUID.randomUUID().toString().substring(0, 6), "2026-01-01");
        barnWithCattle(a, lot, heads);
        List<UUID> cows = jdbc.queryForList("select id from cattle where production_batch_id=? order by code", UUID.class, lot);
        // The cows' lot history says they are in the lot (a sale closes it).
        for (UUID c : cows)
            jdbc.update("update cattle_batch_memberships set production_batch_id=? where cattle_id=? and effective_to is null", lot, c);
        var items = cows.stream().map(c -> Map.<String, Object>of("cattleId", c, "preparationStatus", "PLANNED")).toList();
        var body = new HashMap<String, Object>(Map.of("name", "Bán lô", "expectedSaleDate", pickup.toLocalDate().toString(), "items", items,
                "buyer", "Anh Tư", "pricePerKg", 85000, "pickupAt", pickup.withNano(0).toString()));
        String plan = call(write(post("/sale-plans"), a), body, 201).path("id").asText();
        String task = call(write(post("/sale-plans/" + plan + "/weigh-task"), a), Map.of("membershipId", keeper.member()), 201)
                .path("workTaskId").asText();
        return new SaleRunOf(plan, task, cows, lot);
    }

    @Test
    void aSaleRunTakesEachCowsFullReadings() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        var run = saleRun(a, mai, 3, clock.now().plusMinutes(5));
        String task = run.task();
        List<UUID> cows = run.cows();
        start(mai, task);
        // A cow is done with its full readings, never a weight typed alone; "Ổn" is not a sale's.
        call(write(post("/work-tasks/" + task + "/targets/" + cows.get(0)), mai), Map.of("ok", true), 400);
        UUID first = send(mai, cows.get(0), Map.of("forTaskId", task));
        // A cow showing signs is held back, its readings going the usual way; one not found is said so.
        UUID second = send(mai, cows.get(1), Map.of("forTaskId", task, "signs", List.of("DULL")));
        call(write(post("/work-tasks/" + task + "/targets/" + cows.get(2)), mai), Map.of("skipped", "NOT_FOUND", "note", "Không thấy"), 200);
        JsonNode list = read(mai, "/work-tasks/" + task + "/targets");
        assertThat(list.get(0).path("boardedAt").isNull()).as("on the truck").isFalse();
        assertThat(list.get(1).path("boardedAt").isNull()).as("held back").isTrue();
        assertThat(list.get(1).path("readingsTaskId").asText()).isEqualTo(second.toString());
        assertThat(list.get(2).path("boardedAt").isNull()).isTrue();
        // The boarded cow rings no one on its own; the run is handed in once and waits for the owner.
        assertThat(jdbc.queryForObject("select count(*) from notifications where related_resource_id=?", Long.class, first)).isZero();
        JsonNode spec = call(write(post("/work-tasks/" + task + "/hand-in"), mai), Map.of(), 200);
        assertThat(spec.at("/review/state").asText()).isEqualTo("SUBMITTED");
        assertThat(read(a, "/work-tasks/" + task).path("status").asText()).isEqualTo("IN_PROGRESS");
        // The owner's queue has the run and the held cow's readings, not the boarded cow's.
        var queue = read(a, "/work-task-reviews?state=SUBMITTED").findValuesAsText("workTaskId");
        assertThat(queue).contains(task, second.toString()).doesNotContain(first.toString());
        // The boarded cow's readings and the run are accepted only by confirming the delivery.
        call(write(post("/work-tasks/" + first + "/review"), a), Map.of("decision", "ACCEPT"), 409);
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 409);
        assertThat(read(a, "/work-tasks/" + first + "/readings").path("state").asText()).isEqualTo("PENDING");
        // The day's lists: a cow's ticket is part of the run, and both belong to the ticket's lot; another worker sees none.
        JsonNode links = read(mai, "/work-task-links?taskIds=" + task + "," + first);
        var byTask = new HashMap<String, JsonNode>();
        links.forEach(l -> byTask.put(l.path("workTaskId").asText(), l));
        assertThat(byTask.get(first.toString()).path("partOfTaskId").asText()).isEqualTo(task);
        assertThat(byTask.get(task).path("partOfTaskId").isNull()).isTrue();
        assertThat(byTask.get(task).path("lotId").asText()).isEqualTo(run.lot().toString());
        assertThat(byTask.get(first.toString()).path("lotId").asText()).isEqualTo(run.lot().toString());
        assertThat(read(worker(a), "/work-task-links?taskIds=" + task)).isEmpty();
    }

    @Test
    void makingTheRunAgainVoidsItsTickets() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        var run = saleRun(a, mai, 3, clock.now().plusMinutes(5));
        String task = run.task();
        List<UUID> cows = run.cows();
        start(mai, task);
        UUID first = send(mai, cows.get(0), Map.of("forTaskId", task));
        UUID second = send(mai, cows.get(1), Map.of("forTaskId", task, "signs", List.of("DULL")));
        call(write(post("/work-tasks/" + task + "/targets/" + cows.get(2)), mai), Map.of("skipped", "NOT_FOUND", "note", "Không thấy"), 200);
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), Map.of(), 200);
        // Làm lại: the boarded and the skipped cows are done again; the held cow keeps its readings.
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "RETURN"), 400);
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "RETURN", "note", "Cân lại, cân lệch"), 200);
        JsonNode list = read(mai, "/work-tasks/" + task + "/targets");
        assertThat(list.get(0).path("doneAt").isNull()).isTrue();
        assertThat(list.get(0).path("readingsTaskId").isNull()).isTrue();
        assertThat(list.get(1).path("readingsTaskId").asText()).isEqualTo(second.toString());
        assertThat(list.get(2).path("doneAt").isNull()).isTrue();
        // The first readings never enter the record, and their ticket is void (never charged, never sent again).
        assertThat(read(a, "/work-tasks/" + first + "/readings").path("state").asText()).isEqualTo("REJECTED");
        assertThat(jdbc.queryForObject("select status from work_tasks where id=?", String.class, first)).isEqualTo("CANCELLED");
        assertThat(count("growth_records", cows.get(0))).isZero();
        // The worker does them again.
        UUID again = send(mai, cows.get(0), Map.of("forTaskId", task));
        assertThat(read(mai, "/work-tasks/" + task + "/targets").get(0).path("readingsTaskId").asText()).isEqualTo(again.toString());
        call(write(post("/work-tasks/" + task + "/targets/" + cows.get(2)), mai), Map.of("skipped", "OTHER", "note", "Giữ lại, khách chê"), 200);
        assertThat(call(write(post("/work-tasks/" + task + "/hand-in"), mai), Map.of(), 200).at("/review/state").asText()).isEqualTo("SUBMITTED");
    }

    @Test
    void aBuyerWhoNeverCameCostsTheWorkerNothing() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        var run = saleRun(a, mai, 1, clock.now().plusMinutes(5));
        UUID task = UUID.fromString(run.task());
        // The buyer's day was yesterday and the run was never done.
        jdbc.update("update work_tasks set scheduled_at=scheduled_at-interval '1 day', due_at=due_at-interval '1 day' where id=?", task);
        workerPoints.chargeLate(clock.now(), 500);
        assertThat(jdbc.queryForObject("select count(*) from worker_points where work_task_id=?", Long.class, task)).isZero();
        // Khách chưa tới: excused on its own, the owner told once.
        workerPoints.markBuyerLate(clock.now(), 200);
        workerPoints.markBuyerLate(clock.now(), 200);
        assertThat(jdbc.queryForObject("select late_excuse_reason from work_task_specs where work_task_id=?", String.class, task))
                .isEqualTo("BUYER_LATE");
        assertThat(jdbc.queryForObject("select count(*) from notifications where recipient_user_id=? and related_resource_id=? "
                + "and title like 'Khách chưa tới%'", Long.class, a.user(), task)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from worker_points where work_task_id=?", Long.class, task)).isZero();
    }

    @Test
    void theWeighingGoesToTheLotsKeeperByDefault() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        var run = saleRun(a, mai, 1, clock.now().plusMinutes(5));
        // Called off, then handed out again with nobody named: the lot's keeper that day, else the owner names one.
        String plan = run.plan();
        long v = read(a, "/work-tasks/" + run.task()).path("version").asLong();
        call(write(post("/work-tasks/" + run.task() + "/cancel"), a), Map.of("expectedVersion", v, "reason", "Đổi người"), 200);
        call(write(post("/sale-plans/" + plan + "/weigh-task"), a), Map.of(), 400);
        call(write(put("/production-batches/" + run.lot() + "/keepers"), a),
                Map.of("membershipIds", List.of(mai.member()), "fromDate", today().toString()), 200);
        String task = call(write(post("/sale-plans/" + plan + "/weigh-task"), a), Map.of(), 201).path("workTaskId").asText();
        assertThat(jdbc.queryForObject("select assigned_membership_id from work_tasks where id=?::uuid", UUID.class, task)).isEqualTo(mai.member());
    }

    /** The run handed in: the cows given board (healthy readings), the ones in held show a sign, the rest are kept back. */
    void doRun(Actor mai, SaleRunOf run, List<Integer> board, List<Integer> held, List<Integer> kept) throws Exception {
        start(mai, run.task());
        for (int i : board) send(mai, run.cows().get(i), Map.of("forTaskId", run.task()));
        for (int i : held) send(mai, run.cows().get(i), Map.of("forTaskId", run.task(), "signs", List.of("DULL")));
        for (int i : kept)
            call(write(post("/work-tasks/" + run.task() + "/targets/" + run.cows().get(i)), mai), Map.of("skipped", "OTHER", "note", "Giữ lại"), 200);
        call(write(post("/work-tasks/" + run.task() + "/hand-in"), mai), Map.of(), 200);
    }

    long planVersion(Actor a, SaleRunOf run) throws Exception {
        return read(a, "/sale-plans/" + run.plan()).path("version").asLong();
    }

    @Test
    void theDeliveryViewShowsEachCowsReadingsAndTheProvisionalTotal() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        var run = saleRun(a, mai, 3, clock.now().plusMinutes(5));
        doRun(mai, run, List.of(0, 2), List.of(1), List.of());
        JsonNode d = read(a, "/sale-plans/" + run.plan() + "/delivery");
        assertThat(d.path("reviewState").asText()).isEqualTo("SUBMITTED");
        assertThat(d.path("cows").findValuesAsText("outcome")).containsExactly("BOARDED", "HELD", "BOARDED");
        // Every cow carries its full readings: temperature, weight, condition and skin.
        JsonNode first = d.path("cows").get(0);
        assertThat(first.at("/readings/temperature").decimalValue()).isEqualByComparingTo("38.5");
        assertThat(first.at("/readings/weightKg").decimalValue()).isEqualByComparingTo("300");
        assertThat(first.at("/readings/healthy").asBoolean()).isTrue();
        assertThat(first.at("/readings/scans")).hasSize(2);
        assertThat(first.at("/readings/sides")).hasSize(4);
        assertThat(first.path("clearance").path("safe").asBoolean()).isTrue();
        // Tạm tính: the readings' weight × the agreed price, only for the cows on the truck.
        assertThat(first.path("amount").decimalValue()).isEqualByComparingTo("25500000");
        assertThat(d.path("cows").get(1).path("amount").isNull()).isTrue();
        assertThat(d.path("boarded").asInt()).isEqualTo(2);
        assertThat(d.path("totalWeightKg").decimalValue()).isEqualByComparingTo("600");
        assertThat(d.path("totalAmount").decimalValue()).isEqualByComparingTo("51000000");
        // The owner's only; found by its run too (Duyệt kết quả), not by other work.
        call(as(get("/sale-plans/" + run.plan() + "/delivery"), mai), null, 403);
        assertThat(read(a, "/sale-plans/delivery?workTaskId=" + run.task()).path("salePlanId").asText()).isEqualTo(run.plan());
        call(as(get("/sale-plans/delivery?workTaskId=" + UUID.randomUUID()), a), null, 404);
    }

    @Test
    void twoWorkersWeighTheSameCowSeparatelyAndReplayTheirOwnReceipts() throws Exception {
        Actor a = owner();
        UUID cow = jdbc.queryForObject("select id from cattle where barn_id=?", UUID.class, barnWithCattle(a, null, 1));
        String path = "/cattle/" + cow + "/growth-records";
        var workers = List.of(worker(a), worker(a));
        var ids = new ArrayList<UUID>();
        LocalDateTime first = clock.now().minusMinutes(10).withNano(0);
        long before = count("growth_records", cow);
        for (int i = 0; i < workers.size(); i++) {
            Actor who = workers.get(i);
            UUID key = UUID.randomUUID();
            LocalDateTime at = first.plusMinutes(i);
            var body = Map.of("measuredAt", at.toString(), "weightKg", 318, "note", "Same scale");
            var created = call(as(post(path), who).header("Idempotency-Key", key), body, 201);
            var replay = call(as(post(path), who).header("Idempotency-Key", key), body, 201);
            assertThat(replay.path("id")).isEqualTo(created.path("id"));
            UUID id = UUID.fromString(created.path("id").asText());
            ids.add(id);
            assertThat(jdbc.queryForObject("""
                    select count(*) from growth_records where id=? and cattle_id=? and measured_at=?
                    and weight_kg=318 and created_by=?""", Integer.class, id, cow, at, who.user())).isOne();
        }
        assertThat(ids).doesNotHaveDuplicates();
        assertThat(count("growth_records", cow)).isEqualTo(before + 2);
    }

    @Test
    void aPendingSuspectedIllnessIsNotSilentlyLostAtDelivery() throws Exception {
        Actor a = owner();
        Actor keeper = worker(a);
        var run = saleRun(a, keeper, 1, clock.now().plusMinutes(5));
        doRun(keeper, run, List.of(0), List.of(), List.of());
        UUID cow = run.cows().getFirst();
        long preview = planVersion(a, run);
        UUID task = send(keeper, cow, Map.of("temperature", 39.8, "choice", "HOLD", "reason", "Vừa đuổi bò chạy"));
        assertThat(caseOf(a, cow).path("awaiting").asBoolean()).isTrue();
        var blocked = read(a, "/sale-plans/" + run.plan() + "/delivery");
        assertThat(blocked.at("/cows/0/clearance/reasonCode").asText()).isEqualTo("URGENT_HEALTH_REVIEW_PENDING");
        assertThat(blocked.at("/cows/0/clearance/safe").asBoolean()).isFalse();
        call(write(post("/sale-plans/" + run.plan() + "/deliveries"), a), Map.of("expectedVersion", preview), 409);
        assertThat(jdbc.queryForObject("select status from cattle where id=?", String.class, cow)).isEqualTo("ACTIVE");
        assertThat(count("cattle_sale_items", cow)).isZero();
        assertThat(read(a, "/work-tasks/" + task + "/readings").path("reason").asText()).isEqualTo("Vừa đuổi bò chạy");
        assertThat(read(a, "/sale-plans/" + run.plan() + "/delivery")).isEqualTo(blocked);
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        assertThat(read(a, "/sale-plans/" + run.plan() + "/delivery").at("/cows/0/clearance/safe").asBoolean()).isTrue();
    }

    @Test
    void anUrgentReportAfterPreviewBlocksTheEntireDirectSale() throws Exception {
        Actor a = owner();
        Actor keeper = worker(a);
        UUID barn = barnWithCattle(a, null, 2);
        List<UUID> cows = jdbc.queryForList("select id from cattle where barn_id=? order by code", UUID.class, barn);
        var body = Map.of("soldAt", clock.now().minusMinutes(1).withNano(0).toString(),
                "items", cows.stream().map(c -> Map.of("cattleId", c, "actualWeightKg", 300, "pricePerKg", 85000)).toList());
        String preview = call(write(post("/sale-transactions/preview"), a), body, 201).path("id").asText();
        send(keeper, cows.getLast(), Map.of("temperature", 39.8, "choice", "HOLD", "reason", "Vừa đuổi bò chạy"));
        call(write(post("/sale-transactions/confirm"), a), Map.of("previewId", preview), 409);
        call(write(post("/sale-transactions/preview"), a), body, 409);
        for (UUID cow : cows) assertThat(count("cattle_sale_items", cow)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from sale_transactions where farm_id=?", Integer.class, a.farm())).isZero();
    }

    @Test
    void lateWorkerObservationCannotReopenSoldCowOrChangeTheDeliveredTicket() throws Exception {
        Actor a = owner();
        Actor keeper = worker(a);
        var run = saleRun(a, keeper, 2, clock.now().plusMinutes(5));
        UUID cow = run.cows().getFirst();
        var observation = Map.of("cattleId", cow, "observedAt", clock.now().minusHours(1).withNano(0).toString(),
                "symptoms", "Late observation", "severity", "MODERATE", "signs", List.of());
        String inbox = "/late-health-reports";
        var body = Map.of("observation", observation, "weightKg", 315);
        call(write(post(inbox), keeper), body, 409);
        var readings = full(keeper, cow, Map.of("temperature", 39.8, "choice", "HOLD", "reason", "Late reading"));
        doRun(keeper, run, List.of(0, 1), List.of(), List.of());
        String ticket = "/sale-plans/" + run.plan();
        call(write(post(ticket + "/deliveries"), a), Map.of("expectedVersion", planVersion(a, run)), 201);
        var before = read(a, ticket + "/delivery");
        UUID key = UUID.randomUUID();
        for (int attempt = 0; attempt < 2; attempt++) {
            call(as(post("/health-records"), keeper).header("Idempotency-Key", key), observation, 409);
        }
        // The readings picker only addresses active cattle, so no longer exposes this target.
        call(write(post("/work-tasks/readings"), keeper), readings, 404);
        JsonNode saved = call(as(post(inbox), keeper).header("Idempotency-Key", key), body, 201);
        assertThat(saved.path("id").asText()).isNotBlank();
        assertThat(call(as(post(inbox), keeper).header("Idempotency-Key", key), body, 201)).isEqualTo(saved);
        call(as(post(inbox), keeper).header("Idempotency-Key", key), Map.of("observation", observation), 409);
        Actor other = owner();
        call(write(post(inbox), other), body, 404);
        call(as(get(inbox), keeper), null, 403);
        assertThat(read(other, inbox).size()).isZero();
        JsonNode pending = read(a, inbox);
        assertThat(pending.size()).isOne();
        JsonNode row = pending.get(0);
        // Each animal boards separately. The ticket header tracks the last one, not necessarily this cow.
        assertThat(LocalDateTime.parse(row.path("soldAt").asText())).isEqualTo(jdbc.queryForObject(
                "select sold_at from cattle_sale_items where farm_id=? and cattle_id=?", LocalDateTime.class, a.farm(), cow));
        assertThat(row.path("reporterId").asText()).isEqualTo(keeper.user().toString());
        assertThat(row.at("/report/observation/symptoms").asText()).isEqualTo("Late observation");
        assertThat(row.at("/report/weightKg").asInt()).isEqualTo(315);
        assertThat(row.path("receivedAt").asText()).isNotBlank();
        assertThat(row.path("saleId").asText()).isEqualTo(jdbc.queryForObject(
                "select sale_transaction_id from cattle_sale_items where cattle_id=?", UUID.class, cow).toString());
        String review = inbox + "/" + saved.path("id").asText() + "/review";
        var decision = Map.of("note", "Checked with the worker");
        call(write(post(review), keeper), decision, 403);
        call(write(post(review), other), decision, 404);
        call(write(post(review), a), decision, 200);
        call(write(post(review), a), decision, 409);
        assertThat(read(a, inbox).size()).isZero();
        assertThat(read(a, inbox + "?reviewed=true").at("/0/reviewNote").asText()).isEqualTo("Checked with the worker");
        assertThat(jdbc.queryForObject("select count(*) from work_task_readings where cattle_id=? and worker_reason=?",
                Integer.class, cow, "Late reading")).isZero();
        assertThat(read(a, ticket + "/delivery")).isEqualTo(before);
        assertThat(jdbc.queryForObject("select status from cattle where id=?", String.class, cow)).isEqualTo("SOLD");
        assertThat(jdbc.queryForObject("select count(*) from cattle_sale_items where cattle_id=?", Integer.class, cow)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from health_records where cattle_id=? and symptoms=?",
                Integer.class, cow, "Late observation")).isZero();
    }

    @Test
    void twoOwnerSessionsDeliverOneTicketOnceAndReplayTheWinningReceipt() throws Exception {
        Actor a = owner();
        Actor keeper = worker(a);
        var run = saleRun(a, keeper, 1, clock.now().plusMinutes(5));
        doRun(keeper, run, List.of(0), List.of(), List.of());
        String username = jdbc.queryForObject("select username from users where id=?", String.class, a.user());
        var login = call(post("/auth/login").with(r -> { r.setRemoteAddr(username); return r; }),
                Map.of("usernameOrEmail", username, "password", "StrongPass!123"), 200);
        String token = login.path("token").asText();
        assertThat(!token.isBlank() && !token.equals(a.token())).isTrue();
        Actor b = new Actor(token, a.farm(), a.user(), a.member());
        String path = "/sale-plans/" + run.plan() + "/deliveries";
        var body = Map.of("expectedVersion", planVersion(a, run), "keepRest", false);
        assertThat(planVersion(b, run)).isEqualTo(body.get("expectedVersion"));
        call(write(post(path), keeper), body, 403);
        call(write(post(path), owner()), body, 404);
        var keys = List.of(UUID.randomUUID(), UUID.randomUUID());
        var actors = List.of(a, b);
        var ready = new CountDownLatch(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var replies = new ArrayList<Future<Integer>>();
            for (int i = 0; i < 2; i++) {
                var request = as(post(path), actors.get(i)).header("Idempotency-Key", keys.get(i))
                        .contentType("application/json").content(json.writeValueAsString(body));
                replies.add(pool.submit(() -> {
                    ready.countDown();
                    assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
                    return mvc.perform(request).andReturn().getResponse().getStatus();
                }));
            }
            var codes = List.of(replies.get(0).get(30, TimeUnit.SECONDS), replies.get(1).get(30, TimeUnit.SECONDS));
            assertThat(codes).containsExactlyInAnyOrder(201, 409);
            int winner = codes.indexOf(201);
            var replay = call(as(post(path), actors.get(winner)).header("Idempotency-Key", keys.get(winner)), body, 201);
            assertThat(replay.path("cows").findValuesAsText("outcome")).containsExactly("SOLD");
            call(as(post(path), actors.get(winner)).header("Idempotency-Key", keys.get(winner)),
                    Map.of("expectedVersion", body.get("expectedVersion"), "keepRest", true), 409);
        }
        assertThat(jdbc.queryForObject("select count(*) from cattle_sale_items where cattle_id=?",
                Integer.class, run.cows().getFirst())).isOne();
        assertThat(jdbc.queryForObject("select total_amount from sale_transactions where farm_id=?",
                BigDecimal.class, a.farm())).isEqualByComparingTo("25500000");
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=? and route=?",
                Integer.class, a.farm(), path)).isOne();
    }

    @Test
    void aDeliveryWritesReadingsThenSellsEachCowAtItsBoardingTime() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        var run = saleRun(a, mai, 3, clock.now().plusMinutes(5));
        doRun(mai, run, List.of(0, 2), List.of(1), List.of());
        JsonNode targets = read(a, "/work-tasks/" + run.task() + "/targets");
        LocalDateTime boarded0 = LocalDateTime.parse(targets.get(0).path("boardedAt").asText());
        LocalDateTime boarded2 = LocalDateTime.parse(targets.get(2).path("boardedAt").asText());
        UUID ticket0 = UUID.fromString(targets.get(0).path("readingsTaskId").asText());
        long v = planVersion(a, run);
        call(write(post("/sale-plans/" + run.plan() + "/deliveries"), a), Map.of("expectedVersion", v + 1), 409);
        call(write(post("/sale-plans/" + run.plan() + "/deliveries"), mai), Map.of("expectedVersion", v), 403);
        JsonNode done = call(write(post("/sale-plans/" + run.plan() + "/deliveries"), a), Map.of("expectedVersion", v), 201);
        // ② The readings entered the record first, as the worker's, at the time measured (the cow still with us then).
        assertThat(jdbc.queryForObject("select weight_kg from growth_records where cattle_id=? order by measured_at desc limit 1",
                java.math.BigDecimal.class, run.cows().get(0))).isEqualByComparingTo("300");
        assertThat(jdbc.queryForObject("select measured_at from growth_records where cattle_id=? order by measured_at desc limit 1",
                LocalDateTime.class, run.cows().get(0))).isEqualTo(boarded0);
        assertThat(jdbc.queryForObject("select count(*) from health_records where cattle_id=? and temperature is not null",
                Long.class, run.cows().get(0))).isEqualTo(1);
        assertThat(read(a, "/work-tasks/" + ticket0 + "/readings").path("state").asText()).isEqualTo("ACCEPTED");
        JsonNode last = read(a, "/cattle/" + run.cows().get(0) + "/last-check");
        assertThat(last.path("source").asText()).isEqualTo("READINGS");
        assertThat(last.path("healthy").asBoolean()).isTrue();
        assertThat(read(a, "/work-tasks/" + run.task()).path("status").asText()).isEqualTo("COMPLETED");
        assertThat(pointsOf(mai)).filteredOn(l -> l.startsWith("READINGS_OK")).hasSize(2);
        // ③ Sold at the accepted weight × the agreed price, each cow at the time it boarded.
        assertThat(jdbc.queryForObject("select sold_at from cattle_sale_items where cattle_id=?", LocalDateTime.class, run.cows().get(0)))
                .isEqualTo(boarded0);
        assertThat(jdbc.queryForObject("select sold_at from cattle_sale_items where cattle_id=?", LocalDateTime.class, run.cows().get(2)))
                .isEqualTo(boarded2);
        assertThat(jdbc.queryForObject("select total_amount from sale_transactions where farm_id=?", java.math.BigDecimal.class, a.farm()))
                .isEqualByComparingTo("51000000");
        assertThat(jdbc.queryForObject("select buyer_info from sale_transactions where farm_id=?", String.class, a.farm())).isEqualTo("Anh Tư");
        // ④ The cows went; the one held back stays on the farm and leaves the ticket, which is done.
        assertThat(jdbc.queryForList("select status from cattle where id in (?,?,?) order by code", String.class,
                run.cows().get(0), run.cows().get(1), run.cows().get(2))).containsExactly("SOLD", "ACTIVE", "SOLD");
        assertThat(done.path("planStatus").asText()).isEqualTo("COMPLETED");
        assertThat(done.path("cows").findValuesAsText("outcome")).containsExactly("SOLD", "SOLD");
        // Delivered once.
        call(write(post("/sale-plans/" + run.plan() + "/deliveries"), a), Map.of("expectedVersion", done.path("planVersion").asLong()), 409);
    }

    @Test
    void aCowStillInWithdrawalStopsTheWholeDelivery() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        var run = saleRun(a, mai, 2, clock.now().plusMinutes(5));
        doRun(mai, run, List.of(0, 1), List.of(), List.of());
        // Dewormed two days ago with a 28-day withdrawal.
        UUID dosed = UUID.randomUUID();
        String given = clock.now().minusDays(2).withNano(0).toString();
        jdbc.update("insert into work_tasks(id,farm_id,title,status,priority,progress_percent,created_by,assigned_membership_id,"
                + "scheduled_at,due_at) values (?,?,'Tẩy giun','COMPLETED','NORMAL',100,?,?,?::timestamp,?::timestamp)",
                dosed, a.farm(), a.user(), a.member(), given, given);
        jdbc.update("insert into medication_doses(id,farm_id,cattle_id,work_task_id,source,medication_name,withdrawal_period_days,given_at,"
                + "created_by) values (?,?,?,?,'DEWORM','Ivermectin 1%',28,?::timestamp,?)", UUID.randomUUID(), a.farm(), run.cows().get(1),
                dosed, given, a.user());
        JsonNode d = read(a, "/sale-plans/" + run.plan() + "/delivery");
        assertThat(d.path("cows").get(1).at("/clearance/safe").asBoolean()).isFalse();
        // The Xuất bán sheet sees it too, at the buyer's time.
        JsonNode cand = read(a, "/sale-plans/candidates?productionBatchId=" + run.lot() + "&at=" + clock.now().withNano(0));
        assertThat(cand.findValuesAsText("cattleId")).containsExactly(run.cows().get(0).toString(), run.cows().get(1).toString());
        assertThat(cand.get(1).at("/clearance/safe").asBoolean()).isFalse();
        assertThat(cand.get(0).at("/clearance/safe").asBoolean()).isTrue();
        assertThat(d.path("cows").get(1).at("/clearance/reasonCode").asText()).isEqualTo("WITHDRAWAL_PERIOD_ACTIVE");
        call(write(post("/sale-plans/" + run.plan() + "/deliveries"), a), Map.of("expectedVersion", planVersion(a, run)), 409);
        // Nothing written: the cows are here, their readings still wait, the run is still handed in.
        assertThat(jdbc.queryForObject("select count(*) from sale_transactions where farm_id=?", Long.class, a.farm())).isZero();
        assertThat(jdbc.queryForList("select distinct status from cattle where id in (?,?)", String.class, run.cows().get(0), run.cows().get(1)))
                .containsExactly("ACTIVE");
        assertThat(count("growth_records", run.cows().get(0))).isZero();
        assertThat(read(a, "/sale-plans/" + run.plan() + "/delivery").path("reviewState").asText()).isEqualTo("SUBMITTED");
    }

    @Test
    void aDeliveryCanKeepTheRestForALaterRun() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        var run = saleRun(a, mai, 2, clock.now().plusMinutes(5));
        doRun(mai, run, List.of(0), List.of(), List.of(1));
        JsonNode done = call(write(post("/sale-plans/" + run.plan() + "/deliveries"), a),
                Map.of("expectedVersion", planVersion(a, run), "keepRest", true), 201);
        assertThat(done.path("planStatus").asText()).isEqualTo("PARTIALLY_SOLD");
        assertThat(done.path("cows").findValuesAsText("outcome")).containsExactly("SOLD", "KEPT");
        // The next run takes the cow kept back.
        String next = call(write(post("/sale-plans/" + run.plan() + "/weigh-task"), a), Map.of("membershipId", mai.member(),
                "at", clock.now().plusMinutes(5).withNano(0).toString()), 201).path("workTaskId").asText();
        assertThat(read(mai, "/work-tasks/" + next + "/targets").findValuesAsText("cattleId")).containsExactly(run.cows().get(1).toString());
        assertThat(read(a, "/sale-plans/" + run.plan() + "/delivery").path("cows").findValuesAsText("outcome")).containsExactly("SOLD", "LEFT");
    }

    @Test
    void aTicketCancelledAfterHandInCallsOffItsRunAndKeepsTheReadings() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        var run = saleRun(a, mai, 2, clock.now().plusMinutes(5));
        doRun(mai, run, List.of(0), List.of(), List.of(1));
        UUID first = UUID.fromString(read(a, "/work-tasks/" + run.task() + "/targets").get(0).path("readingsTaskId").asText());
        // The buyer pulls out with the run waiting for the owner: the ticket is cancelled and its run goes with it.
        call(write(post("/sale-plans/" + run.plan() + "/cancel"), a), Map.of("expectedVersion", planVersion(a, run), "reason", "Khách bỏ"), 200);
        assertThat(jdbc.queryForObject("select status from work_tasks where id=?::uuid", String.class, run.task())).isEqualTo("CANCELLED");
        // The cow was not sold: its readings leave the delivery and wait for the owner as any readings do.
        var queue = read(a, "/work-task-reviews?state=SUBMITTED").findValuesAsText("workTaskId");
        assertThat(queue).contains(first.toString()).doesNotContain(run.task());
        call(write(post("/work-tasks/" + first + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        assertThat(count("growth_records", run.cows().get(0))).isEqualTo(1);
    }

    @Test
    void aPlainSaleOfATicketsCowsLeavesItsRun() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        var run = saleRun(a, mai, 3, clock.now().plusMinutes(5));
        // One cow sold another way: it leaves the run, the others stay.
        sell(a, run.cows().get(2).toString());
        assertThat(read(mai, "/work-tasks/" + run.task() + "/targets").findValuesAsText("cattleId"))
                .containsExactly(run.cows().get(0).toString(), run.cows().get(1).toString());
        // The rest sold too: the ticket ends and its run is called off (never charged late).
        sell(a, run.cows().get(0).toString());
        sell(a, run.cows().get(1).toString());
        assertThat(jdbc.queryForObject("select status from sale_plans where id=?::uuid", String.class, run.plan())).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("select status from work_tasks where id=?::uuid", String.class, run.task())).isEqualTo("CANCELLED");
    }

    @Test
    void readingsWaitingForReviewDoNotBlockNewWorkForTheWorker() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID cow = jdbc.queryForObject("select id from cattle where barn_id=?", UUID.class, barnWithCattle(a, null, 1));
        // Mai's own readings wait for the owner: work handed in, its time behind it.
        send(mai, cow, Map.of());
        // She can still be given work today (a sale run hands out one such ticket a cow).
        assertThat(taskFor(a, mai, "clean")).isNotBlank();
    }

    /** A cow given a drug with a withdrawal of some days, given at that time (a deworming handed in). */
    void dosed(Actor a, UUID cow, int days, LocalDateTime given) {
        UUID task = UUID.randomUUID();
        String at = given.withNano(0).toString();
        jdbc.update("insert into work_tasks(id,farm_id,title,status,priority,progress_percent,created_by,assigned_membership_id,"
                + "scheduled_at,due_at) values (?,?,'Tẩy giun','COMPLETED','NORMAL',100,?,?,?::timestamp,?::timestamp)",
                task, a.farm(), a.user(), a.member(), at, at);
        jdbc.update("insert into medication_doses(id,farm_id,cattle_id,work_task_id,source,medication_name,withdrawal_period_days,given_at,"
                + "created_by) values (?,?,?,?,'DEWORM','Ivermectin 1%',?,?::timestamp,?)", UUID.randomUUID(), a.farm(), cow, task, days, at,
                a.user());
    }

    @Test
    void aCowStillInWithdrawalAtTheBuyersTimeNeverGoesOnATicket() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID lot = existingLot(jdbc, a.farm(), "Lô PR", "2026-01-01");
        barnWithCattle(a, lot, 3);
        List<UUID> cows = jdbc.queryForList("select id from cattle where production_batch_id=? order by code", UUID.class, lot);
        dosed(a, cows.get(0), 28, clock.now().minusDays(2));
        String pickup = clock.now().plusDays(1).withHour(9).withMinute(0).withSecond(0).withNano(0).toString();
        java.util.function.Function<List<UUID>, Map<String, Object>> ticket = list -> new HashMap<>(Map.of("name", "Bán lô PR",
                "expectedSaleDate", pickup.substring(0, 10), "pricePerKg", 85000, "pickupAt", pickup,
                "items", list.stream().map(c -> Map.<String, Object>of("cattleId", c, "preparationStatus", "PLANNED")).toList()));
        // In withdrawal at the buyer's time: refused, nothing made.
        call(write(post("/sale-plans"), a), ticket.apply(cows), 409);
        assertThat(jdbc.queryForObject("select count(*) from sale_plans where farm_id=?", Long.class, a.farm())).isZero();
        // Without it: made; adding it back is refused too.
        JsonNode made = call(write(post("/sale-plans"), a), ticket.apply(cows.subList(1, 3)), 201);
        String plan = made.path("id").asText();
        call(write(put("/sale-plans/" + plan + "/items"), a), Map.of("expectedVersion", made.path("version").asLong(),
                "items", cows.stream().map(c -> Map.<String, Object>of("cattleId", c, "preparationStatus", "PLANNED")).toList()), 409);
        // A cow dewormed after the ticket was made is not loaded: the run is not handed out with it.
        dosed(a, cows.get(1), 7, clock.now().minusHours(1));
        call(write(post("/sale-plans/" + plan + "/weigh-task"), a), Map.of("membershipId", mai.member()), 409);
        assertThat(jdbc.queryForObject("select weigh_task_id from sale_plans where id=?::uuid", UUID.class, plan)).isNull();
    }

    UUID lotWithPlan(Actor a, LocalDate start) throws Exception {
        var tasks = List.of(
                task("FEED", "Cho ăn · khẩu phần A", "06:00", 30, 1, 40),
                task("FEED", "Cho ăn · khẩu phần A", "16:00", 30, 1, 40),
                task("CARE", "Kiểm tra đàn", "16:30", 30, 1, 40),
                task("VACCINE", "Tiêm tụ huyết trùng", "15:30", 40, 1, 1));
        String template = call(write(post("/care-templates"), a), Map.of("name", "Vỗ béo 40 ngày", "lengthDays", 40,
                "phases", List.of(Map.of("name", "Cả kỳ", "fromDay", 1, "toDay", 40)), "tasks", tasks), 201).path("id").asText();
        String lot = existingLot(jdbc, a.farm(), "Lô T10", start.toString()).toString();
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
        JsonNode spec = call(write(post("/work-tasks/self-reports"), mai), Map.of("taskType", "stockcount",
                "title", "Đếm cám Kho A", "note", "Đếm lại sau khi nhập", "doneAt", done.toString(), "durationMinutes", 20,
                "items", List.of(Map.of("index", 0, "value", 38))), 201);
        UUID task = UUID.fromString(spec.path("workTaskId").asText());
        // Done on one's own is never passed automatically: the owner always sees it (Cho uống's is in FeedCheckIntegrationTest).
        assertThat(spec.path("taskType").asText()).isEqualTo("stockcount");
        assertThat(spec.path("reviewLevel").asText()).isEqualTo("light");
        assertThat(spec.at("/submitted/0/value").asInt()).isEqualTo(38);
        JsonNode work = read(mai, "/work-tasks/" + task);
        assertThat(work.path("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(work.path("assignedMembershipId").asText()).isEqualTo(mai.member().toString());
        assertThat(work.path("title").asText()).isEqualTo("Đếm cám Kho A");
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
    void aWorkersOwnReadingsWaitForTheOwnerAndEnterTheCowsRecordOnceAccepted() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID cow = jdbc.queryForObject("select id from cattle where barn_id=?", UUID.class, barnWithCattle(a, null, 1));
        String code = jdbc.queryForObject("select code from cattle where id=?", String.class, cow);
        long weighIns = count("growth_records", cow);
        UUID scan = scanPreview(mai, cow, VisionResult.Label.HEALTHY);
        UUID key = UUID.randomUUID();
        // One light sign and a skin the AI found clear: watched, not urgent.
        Map<String, Object> body = Map.of("cattleId", cow, "temperature", 38.6, "weightKg", 452.5, "signs", List.of("DULL"),
                "note", "Đứng riêng góc chuồng", "closeUps", closeUps(scan, scanPreview(mai, cow, VisionResult.Label.HEALTHY)),
                "sidePhotoIds", sidePhotos(mai, cow));

        JsonNode spec = call(as(post("/work-tasks/readings"), mai).header("Idempotency-Key", key), body, 201);
        UUID task = UUID.fromString(spec.path("workTaskId").asText());
        assertThat(spec.path("taskType").asText()).isEqualTo("readings");
        assertThat(spec.at("/review/state").asText()).isEqualTo("SUBMITTED");
        // Two photo steps, both optional: photos attached, and the cow where it was taken when sent at once.
        assertThat(spec.path("evidence")).hasSize(2);
        assertThat(spec.at("/evidence/0/optional").asBoolean()).isTrue();
        assertThat(spec.at("/evidence/1/optional").asBoolean()).isTrue();
        assertThat(read(mai, "/work-tasks/" + task).path("title").asText()).isEqualTo("Cập nhật thông số · " + code);
        // What the owner should watch is noted, without the alarm urgent readings ring.
        JsonNode item = StreamSupport.stream(read(a, "/work-task-reviews?state=SUBMITTED").spliterator(), false)
                .filter(i -> i.path("workTaskId").asText().equals(task.toString())).findFirst().orElseThrow();
        assertThat(item.at("/checks/0/key").asText()).isEqualTo("WATCH");
        assertThat(item.at("/checks/0/detail").asText()).isEqualTo("Ủ rũ, đứng một chỗ");
        assertThat(item.path("events").findValuesAsText("event")).containsExactly("SELF_REPORT", "HAND_IN");
        assertThat(jdbc.queryForObject("select count(*) from notifications where farm_id=? and related_resource_id=? and priority='HIGH'",
                Long.class, a.farm(), task)).isZero();
        // Held: nothing in the cow's record yet.
        assertThat(count("health_records", cow)).isZero();
        assertThat(count("growth_records", cow)).isEqualTo(weighIns);
        assertThat(read(a, "/diagnoses?cattleId=" + cow).path("items")).isEmpty();
        JsonNode held = read(a, "/work-tasks/" + task + "/readings");
        assertThat(held.path("cattleCode").asText()).isEqualTo(code);
        assertThat(held.path("urgency").asText()).isEqualTo("NORMAL");
        assertThat(held.path("signals").findValuesAsText("key")).containsExactly("SIGN");
        assertThat(held.path("temperature").decimalValue()).isEqualByComparingTo("38.6");
        assertThat(held.path("weightKg").decimalValue()).isEqualByComparingTo("452.5");
        assertThat(held.path("lastWeightKg").decimalValue()).isEqualByComparingTo("200");
        assertThat(held.path("signLabels").get(0).asText()).isEqualTo("Ủ rũ, đứng một chỗ");
        assertThat(held.path("state").asText()).isEqualTo("PENDING");
        assertThat(held.at("/scan/state").asText()).isEqualTo("PENDING");
        assertThat(held.path("scans")).hasSize(2);
        assertThat(held.path("sides")).hasSize(4);
        // A retry after a lost answer finds the same work.
        assertThat(call(as(post("/work-tasks/readings"), mai).header("Idempotency-Key", key), body, 201).path("workTaskId").asText())
                .isEqualTo(task.toString());

        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        // Everything enters the record together, as the worker's, at the time it was measured.
        var record = jdbc.queryForMap("select temperature, symptoms, note, created_by, observed_at from health_records where cattle_id=?", cow);
        assertThat((java.math.BigDecimal) record.get("temperature")).isEqualByComparingTo("38.6");
        assertThat(record.get("symptoms")).isEqualTo("Cập nhật thông số: Ủ rũ, đứng một chỗ");
        assertThat(record.get("note")).isEqualTo("Đứng riêng góc chuồng");
        assertThat(record.get("created_by")).isEqualTo(mai.user());
        var weigh = jdbc.queryForMap("select weight_kg, created_by, measured_at from growth_records where cattle_id=? order by measured_at desc limit 1", cow);
        assertThat((java.math.BigDecimal) weigh.get("weight_kg")).isEqualByComparingTo("452.5");
        assertThat(weigh.get("created_by")).isEqualTo(mai.user());
        assertThat(weigh.get("measured_at")).isEqualTo(record.get("observed_at"));
        assertThat(read(a, "/diagnoses?cattleId=" + cow).path("items")).hasSize(2);
        JsonNode after = read(mai, "/work-tasks/" + task + "/readings");
        assertThat(after.path("state").asText()).isEqualTo("ACCEPTED");
        assertThat(after.at("/scan/state").asText()).isEqualTo("ACCEPTED");
        assertThat(read(a, "/work-tasks/" + task).path("status").asText()).isEqualTo("COMPLETED");
        // T-F1: accepted plain readings give the worker one point.
        assertThat(pointsOf(mai)).containsExactly("READINGS_OK:1");
        // The cow's log shows the check once, whole: what was measured and seen, and the work its photos belong to;
        // the health and weight lines it wrote are not shown again on their own.
        JsonNode log = read(a, "/cattle/" + cow + "/log");
        var checks = StreamSupport.stream(log.spliterator(), false).filter(e -> e.path("kind").asText().equals("READINGS")).toList();
        assertThat(checks).hasSize(1);
        assertThat(checks.get(0).path("title").asText()).isEqualTo("Cập nhật thông số");
        assertThat(checks.get(0).path("detail").asText()).isEqualTo("38,6 °C · 452,5 kg · Ủ rũ, đứng một chỗ · AI không thấy nốt 92% · Đứng riêng góc chuồng");
        assertThat(checks.get(0).path("taskId").asText()).isEqualTo(task.toString());
        assertThat(checks.get(0).path("by").asText()).isNotBlank();
        String at = checks.get(0).path("at").asText();
        assertThat(StreamSupport.stream(log.spliterator(), false).filter(e -> e.path("at").asText().equals(at)
                && !e.path("kind").asText().equals("CASE")).map(e -> e.path("kind").asText())).containsExactly("READINGS");
        // A sign seen (Ủ rũ) put the cow's case in the book when handed in; accepting it is the owner's decision on it.
        assertThat(StreamSupport.stream(log.spliterator(), false).filter(e -> e.path("kind").asText().equals("CASE"))
                .map(e -> e.path("detail").asText())).containsExactly("Chủ trại duyệt phiếu thông số");
        // The barn's card opens the photos of that check from its latest scan.
        JsonNode slot = StreamSupport.stream(read(a, "/barns/" + jdbc.queryForObject("select barn_id from cattle where id=?",
                UUID.class, cow) + "/slots").path("cattle").spliterator(), false)
                .filter(c -> c.path("id").asText().equals(cow.toString())).findFirst().orElseThrow();
        assertThat(slot.at("/lastSkinScan/workTaskId").asText()).isEqualTo(task.toString());
    }

    @Test
    void returnedReadingsAreRefusedAndSentAgainForTheSameWork() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID barn = barnWithCattle(a, null, 2);
        List<UUID> cows = jdbc.queryForList("select id from cattle where barn_id=? order by code", UUID.class, barn);
        UUID cow = cows.get(0);
        long weighIns = count("growth_records", cow);
        UUID task = UUID.fromString(call(write(post("/work-tasks/readings"), mai), full(mai, cow, Map.of("cattleId", cow, "weightKg", 45.2)), 201)
                .path("workTaskId").asText());
        assertThat(jdbc.queryForObject("select count(*) from notifications where related_resource_id=? and priority='NORMAL'",
                Long.class, task)).isEqualTo(1);
        // Only returned work is sent again, and only for its cow.
        call(write(post("/work-tasks/readings"), mai), full(mai, cow, Map.of("cattleId", cow, "weightKg", 452, "taskId", task)), 409);
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "RETURN", "note", "Cân sai"), 200);
        assertThat(read(mai, "/work-tasks/" + task + "/readings").path("state").asText()).isEqualTo("REJECTED");
        assertThat(count("growth_records", cow)).isEqualTo(weighIns);
        call(write(post("/work-tasks/readings"), mai), full(mai, cows.get(1), Map.of("cattleId", cows.get(1), "weightKg", 452, "taskId", task)), 400);
        call(write(post("/work-tasks/readings"), worker(a)), full(worker(a), cow, Map.of("cattleId", cow, "weightKg", 452, "taskId", task)), 404);

        JsonNode again = call(write(post("/work-tasks/readings"), mai), full(mai, cow, Map.of("cattleId", cow, "weightKg", 452, "taskId", task)), 201);
        assertThat(again.path("workTaskId").asText()).isEqualTo(task.toString());
        assertThat(again.at("/review/state").asText()).isEqualTo("SUBMITTED");
        JsonNode held = read(a, "/work-tasks/" + task + "/readings");
        assertThat(held.path("state").asText()).isEqualTo("PENDING");
        assertThat(held.path("weightKg").decimalValue()).isEqualByComparingTo("452");
        // Sent again, the skin set is taken again: the one before is kept, replaced.
        assertThat(held.path("sides")).hasSize(4);
        assertThat(jdbc.queryForObject("select count(*) from reading_side_photos where work_task_id=? and replaced_at is not null",
                Long.class, task)).isEqualTo(4);
        // Its close-ups both read healthy: nothing placed on the cow.
        assertThat(jdbc.queryForObject("select count(*) from reading_close_ups where work_task_id=?", Long.class, task)).isZero();
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        assertThat(count("growth_records", cow)).isEqualTo(weighIns + 1);
        assertThat(jdbc.queryForObject("select weight_kg from growth_records where cattle_id=? order by measured_at desc limit 1",
                java.math.BigDecimal.class, cow)).isEqualByComparingTo("452");
        assertThat(jdbc.queryForObject("select symptoms from health_records where cattle_id=?", String.class, cow))
                .as("the check sent again is the one in the record").isEqualTo("Cập nhật thông số: khoẻ");
    }

    @Test
    void khoeIsTheWorkersOwnWordAndNeverGoesWithSigns() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        List<UUID> cows = jdbc.queryForList("select id from cattle where barn_id=? order by code", UUID.class, barnWithCattle(a, null, 2));
        // Khoẻ and a sign are never sent together, and "not healthy" is the server's to say, from the signs.
        call(write(post("/work-tasks/readings"), mai), full(mai, cows.get(0), Map.of("healthy", true, "signs", List.of("DULL"))), 400);
        call(write(post("/work-tasks/readings"), mai), full(mai, cows.get(0), Map.of("healthy", true, "otherSigns", List.of("Ho khan"))), 400);
        call(write(post("/work-tasks/readings"), mai), full(mai, cows.get(0), Map.of("healthy", false, "signs", List.of("DULL"))), 400);

        UUID well = send(mai, cows.get(0), full(mai, cows.get(0), Map.of()));
        UUID sick = send(mai, cows.get(1), full(mai, cows.get(1), Map.of("signs", List.of("DULL"))));
        assertThat(read(a, "/work-tasks/" + well + "/readings").path("healthy").asText()).isEqualTo("true");
        assertThat(read(a, "/work-tasks/" + sick + "/readings").path("healthy").asText()).isEqualTo("false");
        assertThatThrownBy(() -> jdbc.update("update work_task_readings set healthy=true where work_task_id=?", sick))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Accepted, the cow's record says what the worker said.
        for (UUID task : List.of(well, sick))
            call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        assertThat(jdbc.queryForObject("select symptoms from health_records where cattle_id=?", String.class, cows.get(0)))
                .isEqualTo("Cập nhật thông số: khoẻ");
        assertThat(jdbc.queryForObject("select symptoms from health_records where cattle_id=?", String.class, cows.get(1)))
                .isEqualTo("Cập nhật thông số: Ủ rũ, đứng một chỗ");
    }

    @Test
    void khoeIsLockedByAnySignOfIllness() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        List<UUID> cows = jdbc.queryForList("select id from cattle where barn_id=? order by code", UUID.class, barnWithCattle(a, null, 3));
        UUID cow = cows.get(0);
        UUID lsd = scanPreview(mai, cow, VisionResult.Label.LSD);
        // Fever, a skin the AI suspects, weight lost: none goes with Khoẻ.
        call(write(post("/work-tasks/readings"), mai), full(mai, cow, Map.of("temperature", 39.5, "healthy", true)), 400);
        call(write(post("/work-tasks/readings"), mai), full(mai, cow, Map.of("closeUps", List.of(suspect(lsd), Map.of("previewId", scanPreview(mai, cow, VisionResult.Label.HEALTHY))),
                "healthy", true)), 400);
        call(write(post("/work-tasks/readings"), mai), full(mai, cow, Map.of("weightKg", 150, "healthy", true)), 400);
        // Neither Khoẻ, nor a sign, nor a signal: the condition is missing.
        var nothing = new HashMap<String, Object>(full(mai, cow, Map.of()));
        nothing.remove("healthy");
        call(write(post("/work-tasks/readings"), mai), nothing, 400);
        assertThat(jdbc.queryForObject("select count(*) from work_task_readings where cattle_id=?", Long.class, cow)).isZero();

        // The signals are the condition: not healthy, with no sign ticked.
        UUID lost = send(mai, cow, Map.of("weightKg", 150));
        UUID fever = send(mai, cows.get(1), Map.of("temperature", 39.5, "choice", "HOLD", "reason", "Vừa vận động"));
        UUID suspect = send(mai, cows.get(2), Map.of("closeUps", List.of(suspect(scanPreview(mai, cows.get(2), VisionResult.Label.LSD)),
                Map.of("previewId", scanPreview(mai, cows.get(2), VisionResult.Label.HEALTHY))), "choice", "HOLD", "reason", "Vết côn trùng cắn"));
        for (UUID task : List.of(lost, fever, suspect))
            assertThat(read(a, "/work-tasks/" + task + "/readings").path("healthy").asText()).isEqualTo("false");
        assertThatThrownBy(() -> jdbc.update("update work_task_readings set healthy=true where work_task_id=?", lost))
                .isInstanceOf(DataIntegrityViolationException.class);
        call(write(post("/work-tasks/" + lost + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        assertThat(jdbc.queryForObject("select symptoms from health_records where cattle_id=?", String.class, cow))
                .isEqualTo("Cập nhật thông số: không khoẻ");
        JsonNode line = StreamSupport.stream(read(a, "/cattle/" + cow + "/log").spliterator(), false)
                .filter(e -> e.path("kind").asText().equals("READINGS")).findFirst().orElseThrow();
        assertThat(line.path("detail").asText()).isEqualTo("38,5 °C · 150 kg · Không khoẻ · AI không thấy nốt 92%");
    }

    @Test
    void sidePhotoReplayMatchesBothAngleAndContent() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID cow = jdbc.queryForObject("select id from cattle where barn_id=?", UUID.class, barnWithCattle(a, null, 1));
        var first = uploadSide(mai, cow, "LEFT", 201, "retry", skinPhoto(3));
        assertThat(uploadSide(mai, cow, "LEFT", 201, "retry", skinPhoto(3))).isEqualTo(first);
        uploadSide(mai, cow, "FRONT", 409, "retry", skinPhoto(3));
        uploadSide(mai, cow, "LEFT", 409, "retry", skinPhoto(4));
        assertThat(uploadSide(worker(a), cow, "FRONT", 201, "retry", skinPhoto(3)).path("id")).isNotEqualTo(first.path("id"));
        assertThat(jdbc.queryForObject("select count(*) from reading_side_photos where farm_id=?", Long.class, a.farm())).isEqualTo(2);
    }

    @Test
    void pendingSidePhotosAreBoundedPerWorkerAndFarm() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID cow = jdbc.queryForObject("select id from cattle where barn_id=?", UUID.class, barnWithCattle(a, null, 1));
        jdbc.update("""
                insert into reading_side_photos(id,farm_id,cattle_id,angle,object_key,media_type,taken_at,taken_by,expires_at,encoded_bytes)
                select gen_random_uuid(),?,?,'LEFT','count','image/png',now(),?,now()+interval '1 day',90
                from generate_series(1,64)""", a.farm(), cow, mai.user());
        sidePhoto(mai, cow, "LEFT", 429);
        sidePhoto(worker(a), cow, "LEFT", 201);
        jdbc.update("""
                insert into reading_side_photos(id,farm_id,cattle_id,angle,object_key,media_type,taken_at,taken_by,expires_at,encoded_bytes)
                select gen_random_uuid(),?,?,'LEFT','count','image/png',now(),?,now()+interval '1 day',90
                from generate_series(1,192)""", a.farm(), cow, mai.user());
        sidePhoto(worker(a), cow, "LEFT", 429);
    }

    @Test
    void unknownLegacySizesCountTowardsBothPendingByteLimits() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID cow = jdbc.queryForObject("select id from cattle where barn_id=?", UUID.class, barnWithCattle(a, null, 1));
        for (int batch = 1; batch <= 4; batch++) {
            jdbc.update("""
                    insert into reading_side_photos(id,farm_id,cattle_id,angle,object_key,media_type,taken_at,taken_by,expires_at)
                    select gen_random_uuid(),?,?,'LEFT','legacy','image/png',now(),?,now()+interval '1 day'
                    from generate_series(1,32)""", a.farm(), cow, mai.user());
            if (batch == 1) sidePhoto(mai, cow, "LEFT", 429);
        }
        sidePhoto(worker(a), cow, "LEFT", 429);
    }

    @Test
    void knownStorageFailureReleasesTheReservation() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID cow = jdbc.queryForObject("select id from cattle where barn_id=?", UUID.class, barnWithCattle(a, null, 1));
        when(storage.putTemporary(any(), any(), any()))
                .thenThrow(new DiagnosisStorageException(DiagnosisStorageException.Reason.KNOWN_FAILURE));
        sidePhoto(mai, cow, "LEFT", 503);
        assertThat(jdbc.queryForObject("select count(*) from reading_side_photos where farm_id=?", Long.class, a.farm())).isZero();
    }

    @Test
    void concurrentSidePhotosShareOneWriteAndCannotBeSentBeforeItFinishes() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID cow = jdbc.queryForObject("select id from cattle where barn_id=?", UUID.class, barnWithCattle(a, null, 1));
        var start = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(invocation -> {
            start.countDown();
            assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            return null;
        }).when(storage).putTemporary(any(), any(), any());
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> uploadSide(mai, cow, "LEFT", 201, "parallel", skinPhoto(3)));
            try {
                assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(jdbc.queryForObject("select count(*) from reading_side_photos where farm_id=?", Long.class, a.farm()))
                        .isEqualTo(1);
                uploadSide(mai, cow, "RIGHT", 409, "parallel", skinPhoto(3));
                var again = pool.submit(() -> uploadSide(mai, cow, "LEFT", 201, "parallel", skinPhoto(3)));
                release.countDown();
                assertThat(again.get(10, TimeUnit.SECONDS)).isEqualTo(first.get(10, TimeUnit.SECONDS));
                verify(storage).putTemporary(any(), any(), any());
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void aStorageTimeoutKeepsACleanupRecordWithoutReusingItsKeyOnRetry() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID cow = jdbc.queryForObject("select id from cattle where barn_id=?", UUID.class, barnWithCattle(a, null, 1));
        when(storage.putTemporary(any(), any(), any()))
                .thenThrow(new DiagnosisStorageException(DiagnosisStorageException.Reason.TIMEOUT))
                .thenAnswer(i -> new DiagnosisImageStorage.StoredImage(i.getArgument(0), i.getArgument(2), ((byte[]) i.getArgument(1)).length));
        uploadSide(mai, cow, "LEFT", 503, "timeout", skinPhoto(3));
        var oldKey = jdbc.queryForObject("select object_key from reading_side_photos where farm_id=?", String.class, a.farm());
        var kept = UUID.fromString(uploadSide(mai, cow, "LEFT", 201, "timeout", skinPhoto(3)).path("id").asText());
        assertThat(jdbc.queryForObject("select object_key from reading_side_photos where id=?", String.class, kept)).isNotEqualTo(oldKey);
        jdbc.update("update reading_side_photos set expires_at=? where object_key=?", clock.now().minusMinutes(1), oldKey);
        sidePhotoService.expire();
        assertThat(jdbc.queryForObject("select count(*) from diagnosis_image_cleanup_tasks where object_key=?", Long.class, oldKey)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from reading_side_photos where id=?", Long.class, kept)).isOne();
    }

    @Test
    void sidePhotosNeverSentAreLetGoWithTheirFiles() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID cow = jdbc.queryForObject("select id from cattle where barn_id=?", UUID.class, barnWithCattle(a, null, 1));
        UUID taken = UUID.fromString(sidePhoto(mai, cow, "LEFT", 201).path("id").asText());
        UUID kept = UUID.fromString(sidePhoto(mai, cow, "FRONT", 201).path("id").asText());
        String takenKey = jdbc.queryForObject("select object_key from reading_side_photos where id=?", String.class, taken);
        assertThat(takenKey).contains("/diagnosis-previews/");
        // Taken again before sending: the one before goes (only its taker removes it), its file queued for deletion.
        call(write(delete("/work-tasks/readings/side-photos/" + taken), worker(a)), null, 404);
        call(write(delete("/work-tasks/readings/side-photos/" + taken), mai), null, 200);
        assertThat(jdbc.queryForObject("select count(*) from diagnosis_image_cleanup_tasks where object_key=?", Long.class, takenKey)).isEqualTo(1);
        // Unsent, it is not shown, and after a day it goes with its file.
        mvc.perform(get("/reading-side-photos/" + kept + "/image").header("Authorization", "Bearer " + a.token())
                .header("X-Farm-Id", a.farm())).andExpect(status().isNotFound());
        String keptKey = jdbc.queryForObject("select object_key from reading_side_photos where id=?", String.class, kept);
        sidePhotoService.expire();
        assertThat(jdbc.queryForObject("select count(*) from reading_side_photos where id=?", Long.class, kept)).isEqualTo(1);
        jdbc.update("update reading_side_photos set expires_at=? where id=?", clock.now().minusMinutes(1), kept);
        sidePhotoService.expire();
        assertThat(jdbc.queryForObject("select count(*) from reading_side_photos where id=?", Long.class, kept)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from diagnosis_image_cleanup_tasks where object_key=?", Long.class, keptKey)).isEqualTo(1);
    }

    @Test
    void readingsAreAFullCheckEveryTime() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID cow = jdbc.queryForObject("select id from cattle where barn_id=?", UUID.class, barnWithCattle(a, null, 1));
        UUID scan = scanPreview(mai, cow, VisionResult.Label.HEALTHY), near = scanPreview(mai, cow, VisionResult.Label.HEALTHY);
        List<UUID> sides = sidePhotos(mai, cow);
        Map<String, Object> whole = Map.of("cattleId", cow, "temperature", 38.5, "weightKg", 301.5, "healthy", true,
                "closeUps", closeUps(scan, near), "sidePhotoIds", sides);
        // Each part is needed: temperature, weight, the condition and the skin set.
        for (String part : List.of("temperature", "weightKg", "healthy", "closeUps", "sidePhotoIds")) {
            var body = new HashMap<String, Object>(whole);
            body.remove(part);
            call(write(post("/work-tasks/readings"), mai), body, 400);
        }
        // The whole set: a photo of each side, two close-ups.
        var one = new HashMap<String, Object>(whole);
        one.put("closeUps", closeUps(scan));
        call(write(post("/work-tasks/readings"), mai), one, 400);
        var off = new HashMap<String, Object>(whole);
        off.put("closeUps", List.of(Map.of("previewId", scan, "side", "LEFT", "pinX", 1.5, "pinY", 0.5),
                Map.of("previewId", near, "side", "LEFT", "pinX", 0.5, "pinY", 0.5)));
        call(write(post("/work-tasks/readings"), mai), off, 400);
        var placedHealthy = new HashMap<String, Object>(whole);
        placedHealthy.put("closeUps", List.of(suspect(scan), Map.of("previewId", near)));
        call(write(post("/work-tasks/readings"), mai), placedHealthy, 409);
        var threeSides = new HashMap<String, Object>(whole);
        threeSides.put("sidePhotoIds", sides.subList(0, 3));
        call(write(post("/work-tasks/readings"), mai), threeSides, 400);
        var twiceLeft = new HashMap<String, Object>(whole);
        twiceLeft.put("sidePhotoIds", List.of(sides.get(0), sides.get(1), sides.get(2), sidePhoto(mai, cow, "LEFT", 201).path("id").asText()));
        call(write(post("/work-tasks/readings"), mai), twiceLeft, 400);
        sidePhoto(mai, cow, "TOP", 400);
        // Another worker's side photos are not theirs to send.
        var others = new HashMap<String, Object>(whole);
        others.put("sidePhotoIds", sidePhotos(worker(a), cow));
        call(write(post("/work-tasks/readings"), mai), others, 404);
        assertThat(jdbc.queryForObject("select count(*) from work_task_readings where cattle_id=?", Long.class, cow)).isZero();

        UUID task = UUID.fromString(call(write(post("/work-tasks/readings"), mai), whole, 201).path("workTaskId").asText());
        JsonNode held = read(a, "/work-tasks/" + task + "/readings");
        assertThat(held.path("sides").findValuesAsText("angle")).containsExactly("LEFT", "FRONT", "RIGHT", "REAR");
        // Both close-ups read healthy: signs of health, not placed on the cow.
        assertThat(held.at("/scans/0/side").isNull()).isTrue();
        assertThat(held.at("/scans/1/pinX").isNull()).isTrue();
        // Sent, the side photos are the work's: sent again they give the same work back (a retry), taken off never.
        assertThat(call(write(post("/work-tasks/readings"), mai), whole, 201).path("workTaskId").asText()).isEqualTo(task.toString());
        call(write(delete("/work-tasks/readings/side-photos/" + sides.get(0)), mai), null, 409);
        // The owner and the worker see them; their thumbnails are of a known edge.
        String photo = held.at("/sides/0/id").asText();
        mvc.perform(get("/reading-side-photos/" + photo + "/image").param("w", "999").header("Authorization", "Bearer " + a.token())
                .header("X-Farm-Id", a.farm())).andExpect(status().isBadRequest());
        Actor stranger = worker(a);
        mvc.perform(get("/reading-side-photos/" + photo + "/image").header("Authorization", "Bearer " + stranger.token())
                .header("X-Farm-Id", stranger.farm())).andExpect(status().isNotFound());
        assertThat(read(a, "/work-tasks/" + task + "/readings").path("weightKg").decimalValue()).isEqualByComparingTo("301.5");
        // The database holds the full check too.
        assertThatThrownBy(() -> jdbc.update("update work_task_readings set weight_kg=null where work_task_id=?", task))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update work_task_readings set healthy=null where work_task_id=?", task))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update work_task_readings set temperature=null where work_task_id=?", task))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    /**
     * A full check of the cow (temperature, weight, one clear AI scan, the condition), with what the test gives in
     * place. Like the app, Khoẻ is ticked only when the server sees no sign of illness in it; else the signals are its
     * condition.
     */
    Map<String, Object> full(Actor by, UUID cow, Map<String, Object> given) throws Exception {
        var body = new HashMap<String, Object>();
        body.put("cattleId", cow);
        body.put("temperature", 38.5);
        body.put("weightKg", 300);
        if (!given.containsKey("closeUps"))
            body.put("closeUps", closeUps(scanPreview(by, cow, VisionResult.Label.HEALTHY), scanPreview(by, cow, VisionResult.Label.HEALTHY)));
        if (!given.containsKey("sidePhotoIds")) body.put("sidePhotoIds", sidePhotos(by, cow));
        body.putAll(given);
        if (!given.containsKey("healthy") && !given.containsKey("signs") && !given.containsKey("otherSigns")) {
            var judged = mvc.perform(write(post("/work-tasks/readings/triage"), by).contentType("application/json")
                    .content(json.writeValueAsString(body))).andReturn().getResponse();
            if (judged.getStatus() != 200 || json.readTree(judged.getContentAsString()).at("/data/signals").isEmpty())
                body.put("healthy", true);
        }
        return body;
    }

    @Test
    void aSkinScanGoesWithAFullCheckAndBadInputIsRefused() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID cow = jdbc.queryForObject("select id from cattle where barn_id=?", UUID.class, barnWithCattle(a, null, 1));
        UUID scan = scanPreview(mai, cow, VisionResult.Label.HEALTHY);
        // Nothing measured, a scan alone, a sign nobody knows, a fever out of range, a cow of another farm, someone
        // else's scan.
        call(write(post("/work-tasks/readings"), mai), Map.of("cattleId", cow, "note", "Khoẻ"), 400);
        call(write(post("/work-tasks/readings"), mai), Map.of("cattleId", cow, "closeUps", closeUps(scan)), 400);
        call(write(post("/work-tasks/readings"), mai), full(mai, cow, Map.of("cattleId", cow, "signs", List.of("NOPE"))), 400);
        call(write(post("/work-tasks/readings"), mai), full(mai, cow, Map.of("cattleId", cow, "temperature", 43)), 400);
        Actor other = owner();
        UUID theirs = jdbc.queryForObject("select id from cattle where barn_id=?", UUID.class, barnWithCattle(other, null, 1));
        List<UUID> mine = sidePhotos(mai, cow);
        UUID second = scanPreview(mai, cow, VisionResult.Label.HEALTHY);
        call(write(post("/work-tasks/readings"), mai), full(mai, theirs, Map.of("cattleId", theirs, "closeUps", closeUps(scan, second),
                "sidePhotoIds", mine)), 404);
        Actor hung = worker(a);
        call(write(post("/work-tasks/readings"), hung), full(hung, cow, Map.of("cattleId", cow, "closeUps", closeUps(scan, second))), 403);
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=?", Long.class, a.farm())).isZero();

        UUID task = UUID.fromString(call(write(post("/work-tasks/readings"), mai), full(mai, cow, Map.of("cattleId", cow,
                "closeUps", closeUps(scan, second), "sidePhotoIds", mine)), 201)
                .path("workTaskId").asText());
        JsonNode held = read(a, "/work-tasks/" + task + "/readings");
        assertThat(held.path("temperature").decimalValue()).isEqualByComparingTo("38.5");
        assertThat(held.at("/scan/label").asText()).isEqualTo("HEALTHY");
        assertThat(read(a, "/work-task-reviews?state=SUBMITTED").findValuesAsText("workTaskId")).contains(task.toString());
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        assertThat(read(a, "/diagnoses?cattleId=" + cow).path("items")).hasSize(2);
        assertThat(jdbc.queryForObject("select symptoms from health_records where cattle_id=?", String.class, cow))
                .isEqualTo("Cập nhật thông số: khoẻ");
    }

    @Test
    void urgentReadingsSentAtOnceSeparateTheCowAndAreConfirmedForTwoPoints() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID cow = jdbc.queryForObject("select id from cattle where barn_id=?", UUID.class, barnWithCattle(a, null, 1));
        UUID isolation = isolationBarn(a);
        long weighIns = count("growth_records", cow);
        // T-A10: the server judges; a fever is urgent and the worker must choose.
        JsonNode judged = call(write(post("/work-tasks/readings/triage"), mai), Map.of("cattleId", cow, "temperature", 40.1), 200);
        assertThat(judged.path("urgency").asText()).isEqualTo("URGENT");
        assertThat(judged.at("/signals/0/key").asText()).isEqualTo("FEVER");
        assertThat(judged.at("/signals/0/strength").asText()).isEqualTo("STRONG");
        assertThat(count("health_records", cow)).as("triage saves nothing").isZero();
        call(write(post("/work-tasks/readings"), mai), full(mai, cow, Map.of("cattleId", cow, "temperature", 40.1, "weightKg", 210)), 400);
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=?", Long.class, a.farm())).isZero();

        UUID task = send(mai, cow, Map.of("temperature", 40.1, "weightKg", 210, "signs", List.of("DULL"), "choice", "SEND",
                "separation", movedTo(isolation)));
        // T-C1: done now, reviewed after.
        assertThat(barnOf(cow)).isEqualTo(isolation);
        assertThat(jdbc.queryForObject("select status from health_cases where cattle_id=?", String.class, cow)).isEqualTo("SUSPECTED");
        assertThat(jdbc.queryForObject("select symptoms from health_records where cattle_id=?", String.class, cow))
                .isEqualTo("Cập nhật thông số khẩn: Sốt cao 40,1 °C · Ủ rũ, đứng một chỗ");
        assertThat(count("growth_records", cow)).as("the weight waits for the owner").isEqualTo(weighIns);
        assertThat(jdbc.queryForObject("select count(*) from notifications where related_resource_id=? and priority='HIGH'",
                Long.class, task)).isEqualTo(1);
        JsonNode held = read(a, "/work-tasks/" + task + "/readings");
        assertThat(held.path("urgency").asText()).isEqualTo("URGENT");
        assertThat(held.path("choice").asText()).isEqualTo("SEND");
        assertThat(queued(a, task).at("/checks/0/key").asText()).isEqualTo("SICK");
        assertThat(queued(a, task).at("/checks/0/detail").asText()).isEqualTo("Khẩn, đã tách: Sốt cao 40,1 °C · Ủ rũ, đứng một chỗ");
        assertThat(pointsOf(mai)).isEmpty();
        // Undecided two hours on, the owner is reminded, once.
        workerPoints.remindUrgent(clock.now().plusHours(1), 100);
        assertThat(jdbc.queryForObject("select count(*) from notifications where related_resource_id=? and title like 'Khẩn chờ duyệt%'",
                Long.class, task)).isZero();
        workerPoints.remindUrgent(clock.now().plusHours(3), 100);
        workerPoints.remindUrgent(clock.now().plusHours(4), 100);
        assertThat(jdbc.queryForObject("select count(*) from notifications where related_resource_id=? and title like 'Khẩn chờ duyệt%'",
                Long.class, task)).isEqualTo(1);
        // T-C8: in the health book the case waits for a decision, marked as waiting for the readings' review.
        JsonNode waiting = caseOf(a, cow);
        assertThat(waiting.path("status").asText()).isEqualTo("SUSPECTED");
        assertThat(waiting.path("awaiting").asBoolean()).isTrue();

        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        // T-C3: the weight follows, the case stays, the worker gets two points.
        assertThat(count("growth_records", cow)).isEqualTo(weighIns + 1);
        assertThat(count("health_records", cow)).as("written once, when sent").isEqualTo(1);
        assertThat(barnOf(cow)).isEqualTo(isolation);
        assertThat(pointsOf(mai)).containsExactly("URGENT_CONFIRMED:2");
        // Accepted, the owner has decided: the case is being handled (watched), nothing waits any more.
        JsonNode handled = caseOf(a, cow);
        assertThat(handled.path("status").asText()).isEqualTo("MONITORING");
        assertThat(handled.path("awaiting").asBoolean()).isFalse();
    }

    JsonNode caseOf(Actor a, UUID cow) throws Exception {
        return StreamSupport.stream(read(a, "/health-cases").spliterator(), false)
                .filter(c -> c.path("cattleId").asText().equals(cow.toString())).findFirst().orElseThrow();
    }

    @Test
    void urgentReadingsSentSayWhereTheCowWasSeparated() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID herd = barnWithCattle(a, null, 1);
        jdbc.update("update barns set name='Chuồng B' where id=?", herd);
        UUID lot = existingLot(jdbc, a.farm(), "Lô nuôi", "2026-01-01");
        UUID home = barnWithCattle(a, lot, 2);
        jdbc.update("update production_batches set barn_id=? where farm_id=? and id=?", home, a.farm(), lot);
        List<UUID> cows = jdbc.queryForList("select id from cattle where farm_id=? and barn_id=? order by code", UUID.class, a.farm(), home);
        UUID empty = emptyBarn(a);
        // T-C6: sent at once, the worker says where the cow went; nowhere said is refused.
        call(write(post("/work-tasks/readings"), mai), full(mai, cows.get(0), Map.of("cattleId", cows.get(0), "temperature", 40.1, "choice", "SEND")), 400);
        // A barn with a herd in it is no place for a sick cow; neither is the barn it stands in.
        call(write(post("/work-tasks/readings"), mai), full(mai, cows.get(0), Map.of("cattleId", cows.get(0), "temperature", 40.1, "choice", "SEND",
                "separation", movedTo(herd))), 400);
        call(write(post("/work-tasks/readings"), mai), full(mai, cows.get(0), Map.of("cattleId", cows.get(0), "temperature", 40.1, "choice", "SEND",
                "separation", movedTo(home))), 400);
        assertThat(barnOf(cows.get(0))).isEqualTo(home);

        // An empty barn will do, with no isolation barn on the farm: the cow keeps its lot, and goes home if refused.
        UUID moved = send(mai, cows.get(0), Map.of("temperature", 40.1, "choice", "SEND", "separation", movedTo(empty)));
        assertThat(barnOf(cows.get(0))).isEqualTo(empty);
        assertThat(jdbc.queryForObject("select production_batch_id from cattle where id=?", UUID.class, cows.get(0))).isEqualTo(lot);
        // The owner reads where the cow went; the photo of it there has its own step.
        JsonNode sent = read(a, "/work-tasks/" + moved + "/readings");
        assertThat(sent.at("/separated/mode").asText()).isEqualTo("MOVED");
        assertThat(sent.at("/separated/barnName").asText()).isEqualTo("Chuồng trống");
        assertThat(queued(a, moved).at("/spec/evidence/1/label").asText()).isEqualTo("Ảnh tách bò");
        call(write(post("/work-tasks/" + moved + "/review"), a), Map.of("decision", "RETURN", "note", "Nhiệt kế hỏng"), 200);
        assertThat(barnOf(cows.get(0))).isEqualTo(home);

        // Kept apart where it stands: the cow stays, its case says so.
        UUID kept = send(mai, cows.get(1), Map.of("temperature", 40.2, "choice", "SEND", "separation", Map.of("mode", "IN_PLACE")));
        assertThat(read(a, "/work-tasks/" + kept + "/readings").at("/separated/mode").asText()).isEqualTo("IN_PLACE");
        assertThat(barnOf(cows.get(1))).isEqualTo(home);
        assertThat(jdbc.queryForObject("select count(*) from health_case_events e join health_cases c on c.id=e.case_id "
                + "where c.cattle_id=? and e.kind='SEPARATED'", Long.class, cows.get(1))).isEqualTo(1);
    }

    @Test
    void aCowSentAtOnceShowsWhatWaitsAndThatItIsKeptApart() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID home = barnWithCattle(a, null, 2);
        List<UUID> cows = jdbc.queryForList("select id from cattle where barn_id=? order by code", UUID.class, home);
        UUID empty = emptyBarn(a);
        // T-C7: sent into an empty barn, the cow is kept apart there (the barn says so), its fever waits for the owner.
        UUID moved = send(mai, cows.get(0), Map.of("temperature", 40.1, "choice", "SEND", "separation", movedTo(empty)));
        JsonNode there = read(a, "/barns/" + empty + "/slots");
        assertThat(there.path("isolated").asInt()).isEqualTo(1);
        assertThat(there.at("/cattle/0/isolation").asText()).isEqualTo("MOVED");
        assertThat(there.at("/cattle/0/pending/0").asText()).isEqualTo("TEMPERATURE");
        // What the readings saw is the cow's state until the owner decides: shown, and marked as waiting.
        assertThat(there.at("/cattle/0/waiting/temperature").decimalValue()).isEqualByComparingTo("40.1");
        JsonNode twin = read(mai, "/cattle/" + cows.get(0) + "/twin");
        assertThat(twin.path("isolation").asText()).isEqualTo("MOVED");
        // A fever says the cow is not healthy: its condition is not well too.
        assertThat(twin.path("pending").toString()).isEqualTo("[\"TEMPERATURE\",\"SIGNS\"]");
        // Accepted: nothing waits any more, the cow stays apart while its case is open.
        call(write(post("/work-tasks/" + moved + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        twin = read(mai, "/cattle/" + cows.get(0) + "/twin");
        assertThat(twin.path("pending")).isEmpty();
        assertThat(twin.path("waiting").isNull()).isTrue();
        assertThat(twin.path("isolation").asText()).isEqualTo("MOVED");

        // Kept apart where it stands: its own barn counts it; refused, it is neither waiting nor apart.
        UUID kept = send(mai, cows.get(1), Map.of("temperature", 40.2, "weightKg", 150, "choice", "SEND",
                "separation", Map.of("mode", "IN_PLACE")));
        JsonNode herd = read(a, "/barns/" + home + "/slots");
        assertThat(herd.path("isolated").asInt()).isEqualTo(1);
        JsonNode cow = StreamSupport.stream(herd.path("cattle").spliterator(), false)
                .filter(c -> c.path("id").asText().equals(cows.get(1).toString())).findFirst().orElseThrow();
        assertThat(cow.path("isolation").asText()).isEqualTo("IN_PLACE");
        assertThat(cow.path("pending").toString()).isEqualTo("[\"TEMPERATURE\",\"WEIGHT\",\"SIGNS\"]");
        call(write(post("/work-tasks/" + kept + "/review"), a), Map.of("decision", "RETURN", "note", "Nhiệt kế hỏng"), 200);
        twin = read(mai, "/cattle/" + cows.get(1) + "/twin");
        assertThat(twin.path("pending")).isEmpty();
        assertThat(twin.path("isolation").isNull()).isTrue();
        assertThat(read(a, "/barns/" + home + "/slots").path("isolated").asInt()).isZero();

        // T-C9: held with a reason, the readings are just as much the cow's state while the owner decides: the fever,
        // the weight that dropped and what was seen show, all of them waiting.
        send(mai, cows.get(1), Map.of("temperature", 40.0, "weightKg", 150, "signs", List.of("DULL"), "choice", "HOLD",
                "reason", "Vừa đuổi bò chạy"));
        twin = read(a, "/cattle/" + cows.get(1) + "/twin");
        assertThat(twin.at("/waiting/temperature").decimalValue()).isEqualByComparingTo("40.0");
        assertThat(twin.at("/waiting/weightKg").decimalValue()).isEqualByComparingTo("150");
        assertThat(twin.at("/waiting/signs").asText()).isEqualTo("Ủ rũ, đứng một chỗ");
        assertThat(twin.path("pending").toString()).isEqualTo("[\"TEMPERATURE\",\"WEIGHT\",\"SIGNS\"]");
    }

    @Test
    void anyReadingsHandedInAreTheCowsStateWholeUntilTheOwnerDecides() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID barn = barnWithCattle(a, null, 1);
        UUID cow = jdbc.queryForObject("select id from cattle where barn_id=?", UUID.class, barn);
        // A plain check, nothing wrong: the whole of it shows as the cow's state, waiting, none of it alarming.
        UUID plain = send(mai, cow, Map.of("temperature", 38.6, "weightKg", 312));
        JsonNode twin = read(a, "/cattle/" + cow + "/twin");
        assertThat(twin.path("held").toString()).isEqualTo("[\"TEMPERATURE\",\"WEIGHT\",\"SKIN\",\"SIGNS\"]");
        assertThat(twin.path("pending")).isEmpty();
        assertThat(twin.at("/waiting/taskId").asText()).isEqualTo(plain.toString());
        assertThat(twin.at("/waiting/temperature").decimalValue()).isEqualByComparingTo("38.6");
        assertThat(twin.at("/waiting/weightKg").decimalValue()).isEqualByComparingTo("312");
        assertThat(twin.at("/waiting/healthy").asBoolean()).isTrue();
        assertThat(twin.at("/waiting/scanLabel").asText()).isEqualTo("HEALTHY");
        JsonNode slot = read(a, "/barns/" + barn + "/slots").at("/cattle/0");
        assertThat(slot.path("held").toString()).isEqualTo("[\"TEMPERATURE\",\"WEIGHT\",\"SKIN\",\"SIGNS\"]");
        assertThat(slot.at("/waiting/healthy").asBoolean()).isTrue();
        // Accepted: it is the record now, nothing waits.
        call(write(post("/work-tasks/" + plain + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        twin = read(a, "/cattle/" + cow + "/twin");
        assertThat(twin.path("held")).isEmpty();
        assertThat(twin.path("waiting").isNull()).isTrue();

        // The latest readings are the cow's state: a newer check stands in for the one before it, until refused (the same
        // weight, so nothing is urgent).
        UUID first = send(mai, cow, Map.of("temperature", 38.4, "weightKg", 312));
        UUID second = send(mai, cow, Map.of("temperature", 38.8, "weightKg", 312));
        assertThat(read(a, "/cattle/" + cow + "/twin").at("/waiting/taskId").asText()).isEqualTo(second.toString());
        call(write(post("/work-tasks/" + second + "/review"), a), Map.of("decision", "RETURN", "note", "Đo lại"), 200);
        assertThat(read(a, "/cattle/" + cow + "/twin").at("/waiting/taskId").asText()).isEqualTo(first.toString());
        call(write(post("/work-tasks/" + first + "/review"), a), Map.of("decision", "RETURN", "note", "Đo lại"), 200);
        twin = read(a, "/cattle/" + cow + "/twin");
        assertThat(twin.path("held")).isEmpty();
        assertThat(twin.path("waiting").isNull()).isTrue();
    }

    long records(UUID cow) {
        return jdbc.queryForObject("select count(*) from health_records where cattle_id=?", Long.class, cow);
    }

    JsonNode closedCaseOf(Actor a, UUID cow) throws Exception {
        return StreamSupport.stream(read(a, "/health-cases?view=CLOSED").spliterator(), false)
                .filter(c -> c.path("cattleId").asText().equals(cow.toString())).findFirst().orElseThrow();
    }

    @Test
    void readingsShowingAnySignOfIllnessOpenTheCowsCaseAtOnceWaitingForTheOwner() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        List<UUID> cows = jdbc.queryForList("select id from cattle where barn_id=? order by code", UUID.class,
                barnWithCattle(a, null, 4));
        // One weak sign (light sign at normal 39.3 °C): plain readings, not urgent, yet a sign of illness: in the book
        // at once, waiting, with no bogus "Hơi sốt" for a normal temperature, and nothing in the record before review.
        UUID mild = send(mai, cows.get(0), Map.of("temperature", 39.3, "signs", List.of("EAT_LESS")));
        JsonNode open = caseOf(a, cows.get(0));
        assertThat(open.path("status").asText()).isEqualTo("SUSPECTED");
        assertThat(open.path("awaiting").asBoolean()).isTrue();
        assertThat(open.path("lastSymptoms").asText()).contains("Ăn giảm").doesNotContain("Hơi sốt");
        assertThat(open.path("lastTemperature").decimalValue()).isEqualByComparingTo("39.3");
        assertThat(records(cows.get(0))).isZero();
        // Accepted: the readings enter the record, in that case, now being handled.
        call(write(post("/work-tasks/" + mild + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        open = caseOf(a, cows.get(0));
        assertThat(open.path("id").asText()).isEqualTo(caseIdOf(mild).toString());
        assertThat(open.path("status").asText()).isEqualTo("MONITORING");
        assertThat(open.path("awaiting").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("select count(*) from health_records where cattle_id=? and case_id=?", Long.class,
                cows.get(0), caseIdOf(mild))).isEqualTo(1);

        // Urgent and held (the worker thinks it a false alarm): in the book all the same, waiting. The owner agreeing it
        // was a false alarm closes it as not sick.
        UUID held = send(mai, cows.get(1), Map.of("temperature", 40.0, "choice", "HOLD", "reason", "Vừa đuổi bò chạy"));
        assertThat(caseOf(a, cows.get(1)).path("awaiting").asBoolean()).isTrue();
        assertThat(caseOf(a, cows.get(1)).path("lastSymptoms").asText()).contains("Sốt cao 40 °C");
        call(write(post("/work-tasks/" + held + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        JsonNode closed = closedCaseOf(a, cows.get(1));
        assertThat(closed.path("outcome").asText()).isEqualTo("NOT_SICK");
        assertThat(closed.path("id").asText()).isEqualTo(caseIdOf(held).toString());

        // Refused, plain readings leave no case behind waiting for nothing: closed as not sick, with the owner's note.
        UUID refused = send(mai, cows.get(2), Map.of("signs", List.of("EAT_LESS")));
        call(write(post("/work-tasks/" + refused + "/review"), a), Map.of("decision", "RETURN", "note", "Nhiệt kế hỏng"), 200);
        closed = closedCaseOf(a, cows.get(2));
        assertThat(closed.path("outcome").asText()).isEqualTo("NOT_SICK");
        assertThat(closed.path("closeNote").asText()).isEqualTo("Nhiệt kế hỏng");
        assertThat(records(cows.get(2))).isZero();

        // Nothing wrong seen: the book is not touched.
        send(mai, cows.get(3), Map.of("temperature", 38.6));
        assertThat(jdbc.queryForObject("select count(*) from health_cases where cattle_id=?", Long.class, cows.get(3))).isZero();
    }

    JsonNode decide(Actor a, JsonNode c, Map<String, Object> body, int code) throws Exception {
        var all = new HashMap<String, Object>(body);
        all.put("expectedVersion", c.path("version").asLong());
        return call(write(post("/health-cases/" + c.path("id").asText() + "/decision"), a), all, code);
    }

    @Test
    void takingUpACaseWaitingOnReadingsInTheBookIsAcceptingThem() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        List<UUID> cows = jdbc.queryForList("select id from cattle where barn_id=? order by code", UUID.class,
                barnWithCattle(a, null, 3));
        // The book says which readings the case waits on.
        UUID mild = send(mai, cows.get(0), Map.of("signs", List.of("EAT_LESS")));
        JsonNode open = caseOf(a, cows.get(0));
        assertThat(open.path("awaitingTaskId").asText()).isEqualTo(mild.toString());
        assertThat(open.path("awaitingHeld").asBoolean()).isFalse();
        // One way to each decision: refusing the readings is done on them, not by closing the case.
        decide(a, open, Map.of("action", "NOT_SICK", "note", "Không sao"), 409);
        // Treating (or watching) the case is accepting the readings: in the record, in this case, the worker's point.
        JsonNode taken = decide(a, open, Map.of("action", "TREAT"), 200);
        assertThat(taken.at("/summary/status").asText()).isEqualTo("TREATING");
        assertThat(taken.at("/summary/awaiting").asBoolean()).isFalse();
        assertThat(read(a, "/work-tasks/" + mild + "/readings").path("state").asText()).isEqualTo("ACCEPTED");
        assertThat(read(a, "/work-tasks/" + mild).path("status").asText()).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("select count(*) from health_records where cattle_id=? and case_id=?", Long.class,
                cows.get(0), caseIdOf(mild))).isEqualTo(1);
        assertThat(pointsOf(mai)).containsExactly("READINGS_OK:1");
        // The case shows its readings whole: the one that put it in the book, and those taken while it is open (newest
        // first), not the refused ones.
        UUID followUp = send(mai, cows.get(0), Map.of("temperature", 38.7));
        UUID refused = send(mai, cows.get(0), Map.of("temperature", 38.8));
        call(write(post("/work-tasks/" + refused + "/review"), a), Map.of("decision", "RETURN", "note", "Đo lại"), 200);
        JsonNode detail = read(a, "/health-cases/" + caseIdOf(mild));
        assertThat(StreamSupport.stream(detail.path("readings").spliterator(), false).map(JsonNode::asText))
                .containsExactly(followUp.toString(), mild.toString());

        UUID watched = send(mai, cows.get(1), Map.of("signs", List.of("EAT_LESS")));
        decide(a, caseOf(a, cows.get(1)), Map.of("action", "WATCH"), 200);
        assertThat(read(a, "/work-tasks/" + watched + "/readings").path("state").asText()).isEqualTo("ACCEPTED");

        // Held by the worker: agreeing or not is the owner's answer on the readings; the book waits for it.
        UUID held = send(mai, cows.get(2), Map.of("temperature", 40.0, "choice", "HOLD", "reason", "Vừa đuổi bò chạy"));
        JsonNode waiting = caseOf(a, cows.get(2));
        assertThat(waiting.path("awaitingHeld").asBoolean()).isTrue();
        decide(a, waiting, Map.of("action", "TREAT"), 409);
        assertThat(read(a, "/work-tasks/" + held + "/readings").path("state").asText()).isEqualTo("PENDING");
    }

    UUID caseIdOf(UUID task) {
        return jdbc.queryForObject("select case_id from work_task_readings where work_task_id=?", UUID.class, task);
    }

    @Test
    void refusedUrgentReadingsMoveTheCowHomeAndTheRecheckSettlesThem() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID home = barnWithCattle(a, null, 1);
        UUID cow = jdbc.queryForObject("select id from cattle where barn_id=?", UUID.class, home);
        String code = jdbc.queryForObject("select code from cattle where id=?", String.class, cow);
        UUID isolation = isolationBarn(a);
        UUID task = send(mai, cow, Map.of("temperature", 40.1, "choice", "SEND", "separation", movedTo(isolation)));
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "RETURN", "note", "Nhiệt kế hỏng"), 200);
        // T-C4: the cow goes home, its case closes, the readings never enter the record.
        assertThat(barnOf(cow)).isEqualTo(home);
        assertThat(jdbc.queryForObject("select outcome from health_cases where cattle_id=?", String.class, cow)).isEqualTo("NOT_SICK");
        assertThat(read(a, "/work-tasks/" + task + "/readings").path("state").asText()).isEqualTo("REJECTED");
        assertThat(pointsOf(mai)).isEmpty();
        // Urgent work is settled by a re-check, never sent again.
        call(write(post("/work-tasks/readings"), mai), full(mai, cow, Map.of("cattleId", cow, "temperature", 38.5, "taskId", task)), 409);
        // T-E2: no other keeper, so an owner re-checks, urgently, within two hours.
        UUID recheck = recheckOf(task);
        var given = jdbc.queryForMap("select title, priority, assigned_membership_id from work_tasks where id=?", recheck);
        assertThat(given.get("title")).isEqualTo("Kiểm tra lại · " + code);
        assertThat(given.get("priority")).isEqualTo("URGENT");
        assertThat(given.get("assigned_membership_id")).isEqualTo(a.member());
        assertThat(read(a, "/work-tasks/" + task + "/readings").path("recheckTaskId").asText()).isEqualTo(recheck.toString());
        call(write(post("/work-tasks/readings"), mai), full(mai, cow, Map.of("cattleId", cow, "temperature", 40.3, "taskId", recheck)), 404);

        // T-E4: the re-check finds the fever; it needs no choice, and once accepted it confirms the worker.
        JsonNode done = call(write(post("/work-tasks/readings"), a), full(a, cow, Map.of("cattleId", cow, "temperature", 40.3, "taskId", recheck)), 201);
        assertThat(done.at("/review/state").asText()).isEqualTo("SUBMITTED");
        assertThat(read(a, "/work-tasks/" + recheck + "/readings").path("recheckOf").asText()).isEqualTo(task.toString());
        call(write(post("/work-tasks/" + recheck + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        assertThat(read(a, "/work-tasks/" + recheck + "/readings").path("recheckOutcome").asText()).isEqualTo("SICK");
        assertThat(read(a, "/work-tasks/" + recheck).path("status").asText()).isEqualTo("COMPLETED");
        assertThat(barnOf(cow)).isEqualTo(isolation);
        assertThat(pointsOf(mai)).containsExactly("RECHECK_CONFIRMED:2");
    }

    @Test
    void heldUrgentReadingsAreJudgedByTheOwnerAndARecheck() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID home = barnWithCattle(a, null, 2);
        List<UUID> cows = jdbc.queryForList("select id from cattle where barn_id=? order by code", UUID.class, home);
        UUID cow = cows.get(0), other = cows.get(1);
        isolationBarn(a);
        // T-D1, T-D2: held only with a reason, and then nothing is done to the cow.
        call(write(post("/work-tasks/readings"), mai), full(mai, cow, Map.of("cattleId", cow, "temperature", 39.8, "choice", "HOLD")), 400);
        UUID task = send(mai, cow, Map.of("temperature", 39.8, "choice", "HOLD", "reason", "Vừa đuổi bò chạy"));
        assertThat(barnOf(cow)).isEqualTo(home);
        assertThat(count("health_records", cow)).isZero();
        // A sign of illness all the same: in the book at once, waiting for the owner.
        assertThat(caseOf(a, cow).path("status").asText()).isEqualTo("SUSPECTED");
        assertThat(caseOf(a, cow).path("awaiting").asBoolean()).isTrue();
        assertThat(read(a, "/work-tasks/" + task + "/readings").path("reason").asText()).isEqualTo("Vừa đuổi bò chạy");
        assertThat(queued(a, task).at("/checks/0/detail").asText()).isEqualTo("Khẩn, không gửi (Vừa đuổi bò chạy): Sốt 39,8 °C");

        // T-D4: the owner disagrees: two points off at once, and a re-check.
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "RETURN", "note", "Sốt thật"), 200);
        assertThat(pointsOf(mai)).containsExactly("HELD_WRONG:-2");
        // The owner thinks it sick: its case stays open, no longer waiting on the readings.
        assertThat(caseOf(a, cow).path("status").asText()).isEqualTo("SUSPECTED");
        assertThat(caseOf(a, cow).path("awaiting").asBoolean()).isFalse();
        UUID recheck = recheckOf(task);
        // T-D5: the re-check finds the cow healthy, so the two points come back.
        call(write(post("/work-tasks/readings"), a), full(a, cow, Map.of("cattleId", cow, "temperature", 38.5, "taskId", recheck)), 201);
        call(write(post("/work-tasks/" + recheck + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        assertThat(read(a, "/work-tasks/" + recheck + "/readings").path("recheckOutcome").asText()).isEqualTo("HEALTHY");
        assertThat(pointsOf(mai)).containsExactly("HELD_REVERSED:2", "HELD_WRONG:-2");
        assertThat(totalOf(mai)).isZero();
        assertThat(barnOf(cow)).isEqualTo(home);
        // Found healthy: the case closes as not sick.
        assertThat(closedCaseOf(a, cow).path("closeNote").asText()).isEqualTo("Kiểm tra lại: bò khoẻ");

        // T-D3: a false alarm the owner agrees with keeps its weight, not its temperature, and gives nothing.
        long weighIns = count("growth_records", other);
        UUID agreed = send(mai, other, Map.of("temperature", 39.9, "weightKg", 207, "choice", "HOLD", "reason", "Nhiệt kế lệch"));
        call(write(post("/work-tasks/" + agreed + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        assertThat(count("health_records", other)).isZero();
        assertThat(closedCaseOf(a, other).path("closeNote").asText()).isEqualTo("Chủ trại đồng ý: báo nhầm");
        assertThat(count("growth_records", other)).isEqualTo(weighIns + 1);
        assertThat(totalOf(mai)).isZero();
    }

    @Test
    void aCowHeldWronglyAndSickOnRecheckKeepsTheLossAndIsSeparated() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID cow = jdbc.queryForObject("select id from cattle where barn_id=?", UUID.class, barnWithCattle(a, null, 1));
        UUID isolation = isolationBarn(a);
        UUID task = send(mai, cow, Map.of("signs", List.of("SKIN_NODULES"), "choice", "HOLD", "reason", "Vết côn trùng cắn"));
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "RETURN", "note", "Nốt rõ"), 200);
        UUID recheck = recheckOf(task);
        // T-D6
        call(write(post("/work-tasks/readings"), a), full(a, cow, Map.of("cattleId", cow, "signs", List.of("SKIN_NODULES"), "taskId", recheck)), 201);
        call(write(post("/work-tasks/" + recheck + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        assertThat(pointsOf(mai)).containsExactly("HELD_WRONG:-2");
        assertThat(barnOf(cow)).isEqualTo(isolation);
        assertThat(jdbc.queryForObject("select count(*) from health_cases where cattle_id=? and status<>'CLOSED'", Long.class, cow)).isEqualTo(1);
    }

    @Test
    void plainReadingsGiveOnePointACowADay() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        List<UUID> cows = jdbc.queryForList("select id from cattle where barn_id=? order by code", UUID.class, barnWithCattle(a, null, 2));
        long weighIns = count("growth_records", cows.get(0));
        // T-F1 … T-F4
        UUID first = send(mai, cows.get(0), Map.of("weightKg", 205));
        UUID again = send(mai, cows.get(0), Map.of("weightKg", 206));
        UUID next = send(mai, cows.get(1), Map.of("weightKg", 207));
        // Use a completed business day so distinct weigh-ins stay on the same date even at midnight.
        LocalDate day = today().minusDays(1);
        jdbc.update("update work_task_readings set measured_at=? where work_task_id in (?,?)", day.atTime(0, 3), first, next);
        jdbc.update("update work_task_readings set measured_at=? where work_task_id=?", day.atTime(0, 8), again);
        assertThat(pointsOf(mai, day)).as("nothing before the owner accepts").isEmpty();
        for (UUID t : List.of(first, again, next)) call(write(post("/work-tasks/" + t + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        assertThat(pointsOf(mai, day)).containsExactly("READINGS_OK:1", "READINGS_OK:1");
        assertThat(count("growth_records", cows.get(0))).as("the second readings still enter the record").isEqualTo(weighIns + 2);
    }

    @Test
    void theSkinSetGoesWithOneReadings() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID cow = jdbc.queryForObject("select id from cattle where barn_id=?", UUID.class, barnWithCattle(a, null, 1));
        isolationBarn(a);
        UUID clear = scanPreview(mai, cow, VisionResult.Label.HEALTHY), lsd = scanPreview(mai, cow, VisionResult.Label.LSD);
        // Two close-ups, no more.
        call(write(post("/work-tasks/readings"), mai), full(mai, cow, Map.of("cattleId", cow, "closeUps",
                closeUps(clear, lsd, scanPreview(mai, cow, VisionResult.Label.HEALTHY)))), 400);
        // T-A7: the surest LSD photo speaks for the pile; the triage reads the scans taken so far, pinned or not.
        JsonNode judged = call(write(post("/work-tasks/readings/triage"), mai), Map.of("cattleId", cow, "closeUps",
                List.of(Map.of("previewId", clear), Map.of("previewId", lsd))), 200);
        assertThat(judged.path("urgency").asText()).isEqualTo("URGENT");
        assertThat(judged.at("/signals/0/key").asText()).isEqualTo("AI");
        assertThat(judged.at("/signals/0/value").asText()).isEqualTo("92");
        // T-B1: with the photo of where the cow was separated to come, the work waits for it before it is handed in.
        // A close-up the AI suspects goes placed on the cow; one it reads healthy is not placed.
        call(write(post("/work-tasks/readings"), mai), full(mai, cow, Map.of("cattleId", cow, "closeUps", closeUps(clear, lsd),
                "choice", "SEND", "photos", 1, "separation", Map.of("mode", "IN_PLACE"))), 400);
        call(write(post("/work-tasks/readings"), mai), full(mai, cow, Map.of("cattleId", cow, "closeUps", List.of(suspect(clear), suspect(lsd)),
                "choice", "SEND", "photos", 1, "separation", Map.of("mode", "IN_PLACE"))), 409);
        JsonNode spec = call(write(post("/work-tasks/readings"), mai), full(mai, cow, Map.of("cattleId", cow, "closeUps", List.of(Map.of("previewId", clear), suspect(lsd)),
                "choice", "SEND", "photos", 1, "separation", Map.of("mode", "IN_PLACE"))), 201);
        UUID task = UUID.fromString(spec.path("workTaskId").asText());
        assertThat(spec.at("/review/state").asText()).isNotEqualTo("SUBMITTED");
        JsonNode set = read(a, "/work-tasks/" + task + "/readings").path("scans");
        assertThat(set).hasSize(2);
        assertThat(StreamSupport.stream(set.spliterator(), false).map(n -> n.path("label").asText() + "@" + n.path("side").asText(""))
                .toList()).containsExactlyInAnyOrder("HEALTHY@", "LSD@LEFT");
        // The cow is separated now, so the owner is rung now, and only once.
        assertThat(jdbc.queryForObject("select count(*) from notifications where related_resource_id=? and priority='HIGH'", Long.class, task)).isEqualTo(1);
        JsonNode handed = call(write(post("/work-tasks/" + task + "/hand-in"), mai), Map.of(), 200);
        assertThat(handed.at("/review/state").asText()).isEqualTo("SUBMITTED");
        assertThat(jdbc.queryForObject("select count(*) from notifications where related_resource_id=? and priority='HIGH'", Long.class, task)).isEqualTo(1);
        // T-B4: accepted, every scan of the pile enters the record.
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        assertThat(read(a, "/diagnoses?cattleId=" + cow).path("items")).hasSize(2);
        assertThat(pointsOf(mai)).containsExactly("URGENT_CONFIRMED:2");
    }

    @Test
    void lateWorkCostsPointsOnce() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        LocalDateTime at = clock.now().plusHours(1).withMinute(0).withSecond(0).withNano(0);
        UUID normal = given(a, mai, "Dọn chuồng", at, "NORMAL"), urgent = given(a, mai, "Tiêm gấp", at.plusHours(1), "URGENT"),
                blocked = given(a, mai, "Sửa máng", at.plusHours(2), "NORMAL");
        call(write(put("/work-tasks/" + blocked + "/spec"), a), Map.of("taskType", "other", "evidence", FIX_STEPS), 200);
        call(write(post("/work-tasks/" + blocked + "/blocked"), mai), Map.of("reason", "MISSING_SUPPLY"), 200);
        // T-G1, T-G2, T-G4
        workerPoints.chargeLate(at.plusHours(5), 100);
        assertThat(pointsOf(mai)).containsExactlyInAnyOrder("LATE_NORMAL:-1", "LATE_URGENT:-2");
        // T-G3
        workerPoints.chargeLate(at.plusHours(6), 100);
        assertThat(totalOf(mai)).isEqualTo(-3);
        assertThat(jdbc.queryForObject("select count(*) from worker_points where work_task_id in (?,?,?)", Long.class, normal, urgent, blocked))
                .isEqualTo(2);
    }

    @Test
    void theOwnerExcusesLateWorkWithWhyAndItsLatePointsComeBack() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        LocalDateTime at = clock.now().plusHours(1).withMinute(0).withSecond(0).withNano(0);
        UUID charged = given(a, mai, "Tiêm gấp", at, "URGENT"), ahead = given(a, mai, "Dọn chuồng", at.plusHours(3), "NORMAL");
        for (UUID task : List.of(charged, ahead)) call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", "clean"), 200);
        workerPoints.chargeLate(at.plusHours(2), 100);
        assertThat(pointsOf(mai)).containsExactly("LATE_URGENT:-2");

        // Only the owner excuses, and "another reason" is written down.
        call(write(post("/work-tasks/" + charged + "/late-excuse"), mai), Map.of("reason", "WEATHER"), 403);
        call(write(post("/work-tasks/" + charged + "/late-excuse"), a), Map.of("reason", "OTHER"), 400);
        JsonNode spec = call(write(post("/work-tasks/" + charged + "/late-excuse"), a), Map.of("reason", "WEATHER", "note", "Mưa bão"), 200);
        assertThat(spec.at("/review/lateExcuseReason").asText()).isEqualTo("WEATHER");
        assertThat(spec.at("/review/lateExcuseNote").asText()).isEqualTo("Mưa bão");
        assertThat(pointsOf(mai)).containsExactlyInAnyOrder("LATE_URGENT:-2", "LATE_EXCUSED:2");
        assertThat(totalOf(mai)).isZero();
        // Once per work.
        call(write(post("/work-tasks/" + charged + "/late-excuse"), a), Map.of("reason", "CALVING"), 409);

        // Excused before it is late: the late scan leaves it alone.
        call(write(post("/work-tasks/" + ahead + "/late-excuse"), a), Map.of("reason", "EARLIER_WORK"), 200);
        workerPoints.chargeLate(at.plusHours(6), 100);
        assertThat(totalOf(mai)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from worker_points where work_task_id=?", Long.class, ahead)).isZero();
    }

    @Test
    void theBookShowsAWorkerTheirOwnLinesAndAnOwnerEveryone() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), lan = worker(a);
        UUID cow = jdbc.queryForObject("select id from cattle where barn_id=?", UUID.class, barnWithCattle(a, null, 1));
        UUID task = send(mai, cow, Map.of("weightKg", 205));
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        String month = "/worker-points?month=" + java.time.YearMonth.from(clock.now());
        assertThat(read(mai, month).findValuesAsText("membershipId")).containsExactly(mai.member().toString());
        assertThat(read(lan, month).findValuesAsText("membershipId")).containsExactly(lan.member().toString());
        JsonNode all = read(a, month);
        assertThat(all.findValuesAsText("membershipId")).contains(mai.member().toString(), lan.member().toString())
                .doesNotContain(a.member().toString());
        assertThat(totalOf(lan)).isZero();
        call(as(get("/worker-points?month=11-2026"), a), null, 400);
    }

    @Test
    void otherWorkDoneForACowLandsInItsRecordOnceAccepted() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID cow = jdbc.queryForObject("select id from cattle where barn_id=?", UUID.class, barnWithCattle(a, null, 1));
        String done = clock.now().minusMinutes(10).withNano(0).toString();
        JsonNode spec = call(write(post("/work-tasks/self-reports"), mai), Map.of("taskType", "other", "title", "Việc khác",
                "note", "Rửa vết xước chân sau", "doneAt", done, "durationMinutes", 15, "cattleIds", List.of(cow)), 201);
        String task = spec.path("workTaskId").asText();
        assertThat(read(a, "/cattle/" + cow + "/twin").path("works")).as("not before the owner accepts").isEmpty();
        // Its photo step is bound like any task's (attachments are not run here): accepted as the owner would.
        jdbc.update("update work_task_specs set review_state='ACCEPTED', handed_in_by=?, handed_in_at=? where work_task_id=?",
                mai.user(), clock.now().withNano(0), UUID.fromString(task));
        JsonNode works = read(a, "/cattle/" + cow + "/twin").path("works");
        assertThat(works).hasSize(1);
        assertThat(works.at("/0/note").asText()).isEqualTo("Rửa vết xước chân sau");
        assertThat(works.at("/0/taskId").asText()).isEqualTo(task);
        assertThat(pointsOf(mai)).as("other work gives no points").isEmpty();
    }

    @Test
    void anAcceptedVaccinationShowsInTheCowsVaccines() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID cow = jdbc.queryForObject("select id from cattle where barn_id=?", UUID.class, barnWithCattle(a, null, 1));
        String done = clock.now().minusMinutes(10).withNano(0).toString();
        // A vaccine task naming the cow, as one handed out from Giao việc or a lot's plan (its own paths are tested elsewhere).
        UUID task = UUID.fromString(call(write(post("/work-tasks/self-reports"), mai), Map.of("taskType", "other",
                "title", "Tiêm LMLM", "doneAt", done, "durationMinutes", 15, "cattleIds", List.of(cow)), 201)
                .path("workTaskId").asText());
        jdbc.update("update work_task_specs set task_type='vacc' where work_task_id=?", task);
        jdbc.update("update work_tasks set title='Tiêm LMLM' where id=?", task);
        assertThat(read(a, "/cattle/" + cow + "/twin").at("/vaccinations/given")).as("not before the owner accepts").isEmpty();
        jdbc.update("update work_task_specs set review_state='ACCEPTED', handed_in_by=?, handed_in_at=? where work_task_id=?",
                mai.user(), clock.now().withNano(0), task);
        JsonNode given = read(a, "/cattle/" + cow + "/twin").at("/vaccinations/given");
        assertThat(given).hasSize(1);
        assertThat(given.at("/0/vaccineName").asText()).isEqualTo("Tiêm LMLM");
        assertThat(given.at("/0/vaccinatedAt").isNull()).isFalse();
        // A cow the worker skipped was not vaccinated.
        jdbc.update("update work_task_targets set skipped='NOT_FOUND', ok=false, results='[]', readings_task_id=null, note=null,"
                + " done_at=coalesce(done_at, now()) where work_task_id=?", task);
        assertThat(read(a, "/cattle/" + cow + "/twin").at("/vaccinations/given")).isEmpty();
    }

    UUID send(Actor worker, UUID cow, Map<String, Object> readings) throws Exception {
        // Each readings is a full check; what the test gives replaces the defaults.
        return UUID.fromString(call(write(post("/work-tasks/readings"), worker), full(worker, cow, readings), 201)
                .path("workTaskId").asText());
    }

    UUID isolationBarn(Actor a) {
        UUID barn = UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status,purpose) values (?,?,'Chuồng cách ly',5,'ACTIVE','ISOLATION')", barn, a.farm());
        return barn;
    }

    UUID emptyBarn(Actor a) {
        UUID barn = UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Chuồng trống',5,'ACTIVE')", barn, a.farm());
        return barn;
    }

    static Map<String, Object> movedTo(UUID barn) {
        return Map.of("mode", "MOVED", "toBarnId", barn);
    }

    UUID barnOf(UUID cow) {
        return jdbc.queryForObject("select barn_id from cattle where id=?", UUID.class, cow);
    }

    UUID recheckOf(UUID task) {
        return jdbc.queryForObject("select work_task_id from reading_rechecks where origin_task_id=?", UUID.class, task);
    }

    JsonNode queued(Actor owner, UUID task) throws Exception {
        return StreamSupport.stream(read(owner, "/work-task-reviews?state=SUBMITTED").spliterator(), false)
                .filter(i -> i.path("workTaskId").asText().equals(task.toString())).findFirst().orElseThrow();
    }

    UUID given(Actor owner, Actor to, String title, LocalDateTime at, String priority) throws Exception {
        return UUID.fromString(call(write(post("/work-tasks"), owner), Map.of("title", title, "scheduledAt", at.toString(),
                "dueAt", at.plusMinutes(30).toString(), "busyUntil", at.plusMinutes(30).toString(), "priority", priority,
                "assignedMembershipId", to.member()), 201).path("id").asText());
    }

    /** The worker's lines this month as KIND:points, newest first. */
    List<String> pointsOf(Actor worker) throws Exception {
        return pointsOf(worker, today());
    }

    List<String> pointsOf(Actor worker, LocalDate day) throws Exception {
        JsonNode month = read(worker, "/worker-points?month=" + YearMonth.from(day));
        return StreamSupport.stream(month.spliterator(), false)
                .filter(m -> m.path("membershipId").asText().equals(worker.member().toString()))
                .flatMap(m -> StreamSupport.stream(m.path("lines").spliterator(), false))
                .map(l -> l.path("kind").asText() + ":" + l.path("points").asInt()).toList();
    }

    int totalOf(Actor worker) throws Exception {
        JsonNode month = read(worker, "/worker-points?month=" + java.time.YearMonth.from(clock.now()));
        return StreamSupport.stream(month.spliterator(), false)
                .filter(m -> m.path("membershipId").asText().equals(worker.member().toString()))
                .mapToInt(m -> m.path("total").asInt()).sum();
    }

    long count(String table, UUID cow) {
        return jdbc.queryForObject("select count(*) from " + table + " where cattle_id=?", Long.class, cow);
    }

    /** A scan the worker took of the cow, ready to save (the AI and the image store are not called). */
    /** AI close-ups of the scans given, as read (a healthy one is not placed). */
    List<Map<String, Object>> closeUps(UUID... scans) {
        return java.util.Arrays.stream(scans).map(s -> Map.<String, Object>of("previewId", s)).toList();
    }

    /** A close-up the AI suspects, placed on the cow's left side. */
    Map<String, Object> suspect(UUID scan) {
        return Map.of("previewId", scan, "side", "LEFT", "pinX", 0.5, "pinY", 0.5);
    }

    /** The four side photos of a cow, sent by a worker before their readings. */
    List<UUID> sidePhotos(Actor by, UUID cow) throws Exception {
        var ids = new ArrayList<UUID>();
        for (String side : List.of("LEFT", "FRONT", "RIGHT", "REAR"))
            ids.add(UUID.fromString(sidePhoto(by, cow, side, 201).path("id").asText()));
        return ids;
    }

    JsonNode sidePhoto(Actor by, UUID cow, String angle, int expected) throws Exception {
        return uploadSide(by, cow, angle, expected, UUID.randomUUID().toString(), skinPhoto(3));
    }

    MockMultipartFile skinPhoto(int width) throws Exception {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, 2, BufferedImage.TYPE_INT_RGB), "png", bytes);
        return new MockMultipartFile("image", "skin.png", "image/png", bytes.toByteArray());
    }

    JsonNode uploadSide(Actor by, UUID cow, String angle, int expected, String key, MockMultipartFile image) throws Exception {
        var r = multipart("/work-tasks/readings/side-photos").file(image).param("cattleId", cow.toString()).param("angle", angle);
        r.with(req -> { req.setRemoteAddr(by.farm().toString()); return req; });
        r.header("Authorization", "Bearer " + by.token()).header("X-Farm-Id", by.farm()).header("Idempotency-Key", key);
        return json.readTree(mvc.perform(r).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString()).path("data");
    }

    UUID scanPreview(Actor by, UUID cow, VisionResult.Label label) {
        UUID id = UUID.randomUUID();
        String digest = "a".repeat(64);
        boolean healthy = label == VisionResult.Label.HEALTHY;
        var result = new VisionResult(label, 91.5, "test-model", healthy ? "Healthy" : "Lumpy Skin Disease",
                "Test result", healthy, 8.2, "Not a clinical diagnosis");
        previews.insert(DiagnosisPreview.createWithKey(id, by.farm(), cow, by.user(), result, digest, "image/png",
                "farms/" + by.farm() + "/diagnosis-previews/" + id + "/" + digest + ".png", null, java.time.Instant.now(),
                java.time.Duration.ofMinutes(15)));
        return id;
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
    void readingsGivenForSomeCowsGoCowByCowEachCowItsOwnTicket() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID lot = lotWithPlan(a, today().minusDays(1));
        barnWithCattle(a, lot, 4);
        List<UUID> herd = jdbc.queryForList("select id from cattle where farm_id=? order by code", UUID.class, a.farm());
        List<UUID> cows = herd.subList(0, 3);
        String task = taskFor(a, mai, "readings");
        // The owner names the cows (one, some or the lot's); the worker reads them in that order with their barn.
        call(write(put("/work-tasks/" + task + "/targets"), a), Map.of("cattleIds", cows), 200);
        call(write(put("/work-tasks/" + task + "/targets"), mai), Map.of("cattleIds", cows), 403);
        assertThat(read(mai, "/work-tasks/" + task + "/targets").findValuesAsText("cattleId"))
                .containsExactly(cows.stream().map(UUID::toString).toArray(String[]::new));
        // Each cow is its own Cập nhật thông số, sent while the work is under way, once.
        call(write(post("/work-tasks/readings"), mai), full(mai, cows.get(0), Map.of("forTaskId", task)), 409);
        start(mai, task);
        UUID first = send(mai, cows.get(0), Map.of("forTaskId", task));
        call(write(post("/work-tasks/readings"), mai), full(mai, cows.get(0), Map.of("forTaskId", task)), 409);
        // A cow not on the work is not of it.
        call(write(post("/work-tasks/readings"), mai), full(mai, herd.get(3), Map.of("forTaskId", task)), 404);
        // A cow is skipped only with why; "Ổn" is a herd check's, not a full check's; values go with the readings.
        call(write(post("/work-tasks/" + task + "/targets/" + cows.get(1)), mai), Map.of("skipped", "SICK"), 400);
        call(write(post("/work-tasks/" + task + "/targets/" + cows.get(1)), mai), Map.of("ok", true), 400);
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), Map.of(), 400);
        call(write(post("/work-tasks/" + task + "/targets/" + cows.get(1)), mai), Map.of("skipped", "SICK", "note", "Đang nằm, không dắt ra cân được"), 200);
        UUID third = send(mai, cows.get(2), Map.of("forTaskId", task));
        JsonNode list = read(a, "/work-tasks/" + task + "/targets");
        assertThat(list.get(0).path("readingsTaskId").asText()).isEqualTo(first.toString());
        assertThat(list.get(1).path("note").asText()).isEqualTo("Đang nằm, không dắt ra cân được");
        assertThat(list.get(2).path("readingsTaskId").asText()).isEqualTo(third.toString());
        // Every cow in: the work is done; each cow's readings wait for the owner on their own.
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), Map.of(), 200);
        assertThat(read(a, "/work-tasks/" + task).path("status").asText()).isEqualTo("COMPLETED");
        for (UUID t : List.of(first, third))
            assertThat(read(a, "/work-tasks/" + t + "/readings").path("state").asText()).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("select count(*) from work_task_readings where farm_id=?", Long.class, a.farm())).isEqualTo(2);
    }

    @Test
    void aHerdCheckLooksOverEachCowAndTheOwnerSeesTheOnesNotFound() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID lot = lotWithPlan(a, today().minusDays(1));
        barnWithCattle(a, lot, 3);
        List<UUID> cows = jdbc.queryForList("select id from cattle where farm_id=? order by code", UUID.class, a.farm());
        String task = taskFor(a, mai, "herdcheck");
        call(write(put("/work-tasks/" + task + "/targets"), a), Map.of("cattleIds", cows), 200);
        start(mai, task);
        // Ổn with one tap; a cow showing signs gets its Cập nhật thông số (in the book at once); one not found, with a note.
        call(write(post("/work-tasks/" + task + "/targets/" + cows.get(0)), mai), Map.of("ok", true, "items",
                List.of(Map.of("index", 0, "value", 38.6))), 400);
        call(write(post("/work-tasks/" + task + "/targets/" + cows.get(0)), mai), Map.of("ok", true), 200);
        call(write(post("/work-tasks/" + task + "/targets/" + cows.get(0)), mai), Map.of("ok", true), 409);
        UUID sick = send(mai, cows.get(1), Map.of("forTaskId", task, "signs", List.of("EAT_LESS")));
        assertThat(caseOf(a, cows.get(1)).path("awaiting").asBoolean()).isTrue();
        call(write(post("/work-tasks/" + task + "/targets/" + cows.get(2)), mai), Map.of("skipped", "NOT_FOUND"), 400);
        call(write(post("/work-tasks/" + task + "/targets/" + cows.get(2)), mai), Map.of("skipped", "NOT_FOUND", "note", "Không có ở chuồng"), 200);
        JsonNode list = read(a, "/work-tasks/" + task + "/targets");
        assertThat(list.get(0).path("ok").asBoolean()).isTrue();
        assertThat(list.get(1).path("readingsTaskId").asText()).isEqualTo(sick.toString());
        // A cow not found sends the check to the owner, saying which.
        JsonNode handed = call(write(post("/work-tasks/" + task + "/hand-in"), mai), Map.of(), 200);
        assertThat(handed.at("/review/state").asText()).isEqualTo("SUBMITTED");
        String code = jdbc.queryForObject("select code from cattle where id=?", String.class, cows.get(2));
        JsonNode item = StreamSupport.stream(read(a, "/work-task-reviews?state=SUBMITTED").spliterator(), false)
                .filter(i -> i.path("workTaskId").asText().equals(task)).findFirst().orElseThrow();
        assertThat(item.at("/checks/0/key").asText()).isEqualTo("MISSING");
        assertThat(item.at("/checks/0/detail").asText()).isEqualTo("Không thấy: " + code + " (Không có ở chuồng)");

        // Every cow seen: done by itself.
        Actor lan = worker(a);
        String quiet = taskFor(a, lan, "herdcheck");
        call(write(put("/work-tasks/" + quiet + "/targets"), a), Map.of("cattleIds", List.of(cows.get(0))), 200);
        start(lan, quiet);
        call(write(post("/work-tasks/" + quiet + "/targets/" + cows.get(0)), lan), Map.of("ok", true), 200);
        call(write(post("/work-tasks/" + quiet + "/hand-in"), lan), Map.of(), 200);
        assertThat(read(a, "/work-tasks/" + quiet).path("status").asText()).isEqualTo("COMPLETED");
    }

    @Test
    void aCowsLastCheckInItsRecordShowsItsSkinSetToEveryoneOfTheFarm() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        Actor lan = worker(a);
        UUID cow = jdbc.queryForObject("select id from cattle where barn_id=?", UUID.class, barnWithCattle(a, null, 1));
        // Nothing checked yet: nothing to show.
        assertThat(call(as(get("/cattle/" + cow + "/last-check"), lan), null, 200).isNull()).isTrue();
        UUID task = send(mai, cow, Map.of("temperature", 38.6, "weightKg", 305));
        // Held: not the cow's yet, and its photos stay the owner's and the sender's.
        assertThat(call(as(get("/cattle/" + cow + "/last-check"), lan), null, 200).isNull()).isTrue();
        String side = jdbc.queryForObject("select id::text from reading_side_photos where work_task_id=? and angle='LEFT'", String.class, task);
        call(as(get("/reading-side-photos/" + side + "/image"), lan), null, 404);
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        // Accepted: the check is the cow's last, its sides in order then the two close-ups, seen by anyone of the farm.
        JsonNode last = call(as(get("/cattle/" + cow + "/last-check"), lan), null, 200);
        assertThat(last.path("source").asText()).isEqualTo("READINGS");
        assertThat(last.path("temperature").decimalValue()).isEqualByComparingTo("38.6");
        assertThat(last.path("weightKg").decimalValue()).isEqualByComparingTo("305");
        assertThat(last.path("shots").findValuesAsText("kind")).containsExactly("SIDE", "SIDE", "SIDE", "SIDE", "AI", "AI");
        assertThat(last.path("shots").findValuesAsText("angle").subList(0, 4)).containsExactly("LEFT", "FRONT", "RIGHT", "REAR");
        assertThat(last.at("/shots/0/imagePath").asText()).isEqualTo("/reading-side-photos/" + side + "/image");
        assertThat(last.at("/shots/4/imagePath").asText()).startsWith("/diagnoses/");
        // Another farm's cow is nothing to this farm.
        assertThat(call(as(get("/cattle/" + cow + "/last-check"), owner()), null, 200).isNull()).isTrue();
    }

    @Test
    void theOldMeasuringKindsAreGone() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        String task = call(write(post("/work-tasks"), a), Map.of("title", "Đo nhiệt", "scheduledAt", clock.now().plusMinutes(5).format(LOCAL),
                "dueAt", clock.now().plusMinutes(65).format(LOCAL), "priority", "NORMAL", "assignedMembershipId", mai.member(),
                "busyUntil", clock.now().plusMinutes(65).format(LOCAL)), 201).path("id").asText();
        for (String old : List.of("temp", "weigh", "skin", "headcount"))
            call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", old), 400);
        // Bò chết is gone; Tiêu huỷ is given from a cow's case only, never as other work or in a plan.
        call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", "dead"), 400);
        call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", "cull"), 400);
        // Điều trị is a case's protocol, never other work; Cách ly, tái nhập is gone (a move does it).
        call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", "treat"), 400);
        call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", "iso"), 400);
        call(write(post("/care-templates"), a), Map.of("name", "Thuốc lô", "lengthDays", 10,
                "phases", List.of(Map.of("name", "Cả kỳ", "fromDay", 1, "toDay", 10)),
                "tasks", List.of(Map.of("kind", "CARE", "type", "treat", "title", "Điều trị", "time", "07:30", "durationMinutes", 15,
                        "fromDay", 1, "toDay", 1))), 400);
        call(write(post("/care-templates"), a), Map.of("name", "Huỷ", "lengthDays", 10,
                "phases", List.of(Map.of("name", "Cả kỳ", "fromDay", 1, "toDay", 10)),
                "tasks", List.of(Map.of("kind", "CARE", "type", "cull", "title", "Tiêu huỷ", "time", "07:30", "durationMinutes", 15,
                        "fromDay", 1, "toDay", 1))), 400);
        call(write(post("/work-tasks/self-reports"), mai), Map.of("taskType", "temp",
                "doneAt", clock.now().minusMinutes(1).withNano(0).toString(), "durationMinutes", 30), 400);
        call(write(post("/care-templates"), a), Map.of("name", "Cũ", "lengthDays", 10,
                "phases", List.of(Map.of("name", "Cả kỳ", "fromDay", 1, "toDay", 10)),
                "tasks", List.of(Map.of("kind", "CARE", "type", "temp", "title", "Đo nhiệt", "time", "07:30", "durationMinutes", 15,
                        "fromDay", 1, "toDay", 10))), 400);
        // A measuring item named the old way is the one Cập nhật thông số; looking over the herd is Kiểm tra đàn.
        UUID lot = lotWithPlan(a, today().minusDays(1));
        JsonNode items = read(a, "/care-plans/day?date=" + today()).path("items");
        assertThat(StreamSupport.stream(items.spliterator(), false).map(i -> i.path("taskType").asText()))
                .doesNotContain("temp", "weigh", "skin", "headcount").contains("herdcheck");
        assertThat(lot).isNotNull();
    }

    Actor owner() throws Exception {
        String n = "tacc_" + UUID.randomUUID().toString().replace("-", "");
        var d = call(post("/test/farms").with(r -> { r.setRemoteAddr(n); return r; }),
                Map.of("username", n, "email", n + "@example.test", "password", "StrongPass!123", "farmName", n), 201);
        Actor a = new Actor(d.path("token").asText(), UUID.fromString(d.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(d.at("/user/id").asText()), UUID.fromString(d.at("/user/memberships/0/id").asText()));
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
        return r.with(req -> { req.setRemoteAddr(a.farm().toString()); return req; })
                .header("Authorization", "Bearer " + a.token()).header("X-Farm-Id", a.farm());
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
