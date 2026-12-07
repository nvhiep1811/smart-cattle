package com.smartcattle.core_service.integration.operations.acceptance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentProcessingService;
import com.smartcattle.core_service.domain.operations.acceptance.WorkerPointsService;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.testsupport.attachment.AttachmentProcessingFixtures;
import com.smartcattle.core_service.testsupport.attachment.AttachmentStorageFixture;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The server's checks of a handed-in feeding: bags (open bags + taken - poured), the lot's ration, reused photos and
 * the pace between the trough photos. All pass: an automatic feeding passes and its open bags stay in the barn. One
 * fails: the feeding is suspect, waits for the owner and the owner is told at once; the worker never sees the checks.
 */
@SpringBootTest(properties = {"spring.flyway.default-schema=feed_check_verify",
        "spring.jpa.properties.hibernate.default_schema=feed_check_verify", "spring.datasource.hikari.schema=feed_check_verify",
        "app.attachments.enabled=true", "app.attachments.storage-max-bytes=4294967296",
        "app.attachments.farm-storage-max-bytes=1073741824", "operations.review.random-check-rate=0",
        // Meals here are at fixed plan times while the suite runs at any hour; TIMING has its own test.
        "operations.review.meal-window=PT24H"})
@AutoConfigureMockMvc
@Import({AttachmentStorageFixture.StorageConfig.class, AttachmentProcessingFixtures.ProcessingConfig.class})
class FeedCheckIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired OperationsClock clock;
    @Autowired WorkerPointsService points;
    @Autowired AttachmentProcessingService processing;
    @Autowired AttachmentStorageFixture.FakeStorage storage;
    @Autowired AttachmentProcessingFixtures.FixtureScanner scanner;
    @Autowired AttachmentProcessingFixtures.FixtureValidation validation;
    record Actor(String token, UUID farm, UUID user, UUID member) { }
    final List<Actor> actors = new ArrayList<>();

    @BeforeEach void reset() { storage.reset(); scanner.reset(); validation.unavailable = false; }

    @Test
    void theOldOpenBagsCountIsGone() {
        // Feeding counts whole bags poured, checked against the ration; open bags left in a barn are not kept any more.
        assertThat(exists("barn_feed_bags")).isFalse();
        assertThat(exists("lot_feed_troughs")).isTrue();
    }

    @Test
    void anHonestFeedingOfTheSuggestedBagsIsAcceptedAtOnceAndDrawsTheStore() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        // 5 head x a bag each: five bags.
        var lot = lotFedFromPlan(a, 5);
        String task = assign(a, mai, lot.id(), "06:00");
        start(a, task);
        JsonNode spec = call(as(get("/work-task-specs?taskIds=" + task), mai), null, 200).get(0);
        assertThat(spec.path("rationBags").decimalValue()).isEqualByComparingTo("5");
        assertThat(spec.path("evidence").findValuesAsText("kind")).containsExactly("cam", "trough", "num", "cam");
        feed(mai, task, "EMPTY", 5, 0x336633, 0x88aa44);

        JsonNode in = call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 200);
        assertThat(in.at("/review/state").asText()).isEqualTo("ACCEPTED");
        JsonNode done = call(as(get("/work-task-reviews?state=ACCEPTED"), a), null, 200).get(0);
        assertThat(done.path("checks").findValuesAsText("key")).containsExactly("RATION", "PHOTO_REUSE");
        assertThat(done.path("checks").findValuesAsText("result")).containsOnly("PASS");
        // Five bags of a feed counted in bags into the lot's feed log, which draws the store down.
        var log = jdbc.queryForMap("select quantity, production_batch_id, status, work_task_id, fed_by from daily_feed_logs where farm_id=?", a.farm());
        assertThat((BigDecimal) log.get("quantity")).isEqualByComparingTo("5");
        assertThat(log.get("production_batch_id")).isEqualTo(lot.id());
        // Provenance (B2): the log names its task and the worker who fed, even when accepted at once.
        assertThat(log.get("work_task_id")).isEqualTo(UUID.fromString(task));
        assertThat(log.get("fed_by")).isEqualTo(mai.user());
    }

    @Test
    void pouringOtherThanSuggestedNeedsAReasonAndWaitsForTheOwner() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        var lot = lotFedFromPlan(a, 5);
        String task = assign(a, mai, lot.id(), "06:00");
        start(a, task);
        feed(mai, task, "LEFT", 6, 0x336633, 0x88aa44);

        call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 400);
        JsonNode in = call(write(post("/work-tasks/" + task + "/hand-in"), mai), Map.of("note", "Thêm một bao cho bê yếu"), 200);
        assertThat(in.at("/review/state").asText()).isEqualTo("SUBMITTED");
        JsonNode waiting = call(as(get("/work-task-reviews?state=SUBMITTED"), a), null, 200).get(0);
        assertThat(waiting.path("suspect").asBoolean()).isFalse();
        JsonNode ration = waiting.path("checks").get(0);
        assertThat(ration.path("result").asText()).isEqualTo("WARN");
        assertThat(ration.path("detail").asText()).contains("Đổ 6 bao, gợi ý 5 bao").contains("Thêm một bao cho bê yếu");
        // Nothing in the feed log until the owner accepts.
        assertThat(jdbc.queryForObject("select count(*) from daily_feed_logs where farm_id=?", Integer.class, a.farm())).isZero();
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        var log = jdbc.queryForMap("select quantity, work_task_id, fed_by, created_by from daily_feed_logs where farm_id=?", a.farm());
        assertThat((BigDecimal) log.get("quantity")).isEqualByComparingTo("6");
        // Provenance (B2): the worker fed, the owner approved (and so booked) it.
        assertThat(log.get("work_task_id")).isEqualTo(UUID.fromString(task));
        assertThat(log.get("fed_by")).isEqualTo(mai.user());
        assertThat(log.get("created_by")).isEqualTo(a.user());
    }

    @Test
    void theSamePhotoTwiceIsSuspectAndTheOwnerIsToldAtOnce() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        var lot = lotFedFromPlan(a, 5);
        String task = assign(a, mai, lot.id(), "06:00");
        start(a, task);
        feed(mai, task, "EMPTY", 5, 0x336633, 0x336633);

        JsonNode in = call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 200);
        assertThat(in.at("/review/state").asText()).isEqualTo("SUBMITTED");
        JsonNode waiting = call(as(get("/work-task-reviews?state=SUBMITTED"), a), null, 200).get(0);
        assertThat(waiting.path("suspect").asBoolean()).isTrue();
        assertThat(waiting.path("checks").findValuesAsText("result")).containsExactly("PASS", "FAIL");
        assertThat(jdbc.queryForObject("""
                select count(*) from notifications where farm_id=? and recipient_user_id=? and priority='HIGH' and title like 'Nghi vấn:%'
                """, Integer.class, a.farm(), a.user())).isEqualTo(1);
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 400);
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT_ANYWAY", "note", "Đã ra chuồng xem"), 200);
    }

    @Test
    void aStockReceiptOfTwoItemsIsCountedBlindPhotographedAndBookedOnceAccepted() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID feed = UUID.randomUUID(), drug = UUID.randomUUID();
        jdbc.update("insert into feed_types(id,farm_id,name,unit,kg_per_unit,reference_price,status) values (?,?,'Cám tăng trọng','bao',25,300000,'ACTIVE')", feed, a.farm());
        jdbc.update("insert into medications(id,farm_id,name,dosage_form,unit,basic_instructions,withdrawal_period_days,reference_price,status) values (?,?,'Ivermectin 1%','Tiêm','chai','Tiêm dưới da',28,90000,'ACTIVE')", drug, a.farm());
        var local = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
        String from = clock.now().plusMinutes(5).format(local), to = clock.now().plusMinutes(65).format(local);
        String task = call(write(post("/work-tasks"), a), Map.of("title", "Nhập kho", "scheduledAt", from,
                "dueAt", to, "priority", "NORMAL", "assignedMembershipId", mai.member(), "busyUntil", to), 201).path("id").asText();
        assertThat(call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", "stockin"), 200)
                .path("reviewLevel").asText()).isEqualTo("strict");
        // One count per line, then the receipt and the goods.
        var steps = List.of(Map.of("kind", "num", "label", "Số lượng nhận · Cám tăng trọng", "optional", false),
                Map.of("kind", "num", "label", "Số lượng nhận · Ivermectin 1%", "optional", false),
                Map.of("kind", "cam", "label", "Ảnh biên nhận, hoá đơn", "optional", false),
                Map.of("kind", "cam", "label", "Ảnh hàng nhận", "optional", false));
        call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", "stockin", "evidence", steps), 200);
        // The order: 20 bags at 312 500 đ and 10 bottles at 95 000 đ. Only the owner reads it; the worker counts blind.
        call(write(put("/work-tasks/" + task + "/stock-receipt"), a), Map.of("lines", List.of(
                Map.of("kind", "FEED", "itemId", feed, "quantity", 20, "unitPrice", 312500),
                Map.of("kind", "MEDICATION", "itemId", drug, "quantity", 10, "unitPrice", 95000))), 200);
        call(as(get("/work-tasks/" + task + "/stock-receipt"), mai), null, 403);
        start(mai, task);
        evidence(mai, task, 0, 18);
        evidence(mai, task, 1, 10);
        bind(mai, task, 2, photo(mai, task, 0x223344));
        bind(mai, task, 3, photo(mai, task, 0x556677));
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), Map.of("note", "Thiếu 2 bao, xe giao bù"), 200);
        JsonNode checks = call(as(get("/work-task-reviews?state=SUBMITTED"), a), null, 200).get(0).path("checks");
        assertThat(checks.get(0).path("result").asText()).isEqualTo("WARN");
        assertThat(checks.get(0).path("detail").asText()).contains("Cám tăng trọng: đếm 18 bao, đặt 20 bao");
        assertThat(checks.get(1).path("result").asText()).isEqualTo("PASS");
        // Nothing in the store until the owner accepts; then each counted line at its price, costed from now on.
        assertThat(jdbc.queryForObject("select count(*) from inventory_movements where farm_id=?", Integer.class, a.farm())).isZero();
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        assertThat(jdbc.queryForObject("select quantity from inventory_movements where farm_id=? and feed_type_id=?", BigDecimal.class, a.farm(), feed))
                .isEqualByComparingTo("18");
        assertThat(jdbc.queryForObject("select quantity from inventory_movements where farm_id=? and medication_id=?", BigDecimal.class, a.farm(), drug))
                .isEqualByComparingTo("10");
        assertThat(jdbc.queryForObject("select reference_price from feed_types where id=?", BigDecimal.class, feed)).isEqualByComparingTo("312500");
        assertThat(jdbc.queryForObject("select reference_price from medications where id=?", BigDecimal.class, drug)).isEqualByComparingTo("95000");
        // Booked once: the order cannot change any more.
        call(write(put("/work-tasks/" + task + "/stock-receipt"), a), Map.of("lines", List.of(
                Map.of("kind", "FEED", "itemId", feed, "quantity", 20, "unitPrice", 1))), 409);
    }

    @Test
    void theLearnedExtraBagsFollowTheHerdAfterASale() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        var lot = lotFedFromPlan(a, 5);
        // Learned with 5 cows: two bags more each meal.
        jdbc.update("insert into lot_feed_appetite(farm_id,production_batch_id,feed_type_id,bags,heads,since) values (?,?,?,2,5,?)",
                a.farm(), lot.id(), lot.feed(), clock.now().toLocalDate());
        String before = assign(a, mai, lot.id(), "06:00");
        assertThat(call(as(get("/work-task-specs?taskIds=" + before), mai), null, 200).get(0).path("rationBags").decimalValue())
                .isEqualByComparingTo("7");
        // Two cows sold: 3 bags for the 3 left, and the extra scaled to them (2 x 3/5 = 1.2, to the half bag: 1).
        jdbc.update("update cattle set status='SOLD' where id in (select id from cattle where production_batch_id=? limit 2)", lot.id());
        String after = assign(a, mai, lot.id(), "16:00");
        assertThat(call(as(get("/work-task-specs?taskIds=" + after), mai), null, 200).get(0).path("rationBags").decimalValue())
                .isEqualByComparingTo("4");
    }

    @Test
    void threeDaysOfAnEmptyTroughAddABagToEachMeal() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        var lot = lotFedFromPlan(a, 5);
        // The two days before, every meal emptied the trough.
        LocalDate today = clock.now().toLocalDate();
        for (int d = 1; d <= 2; d++)
            jdbc.update("insert into lot_feed_troughs(farm_id,production_batch_id,feed_type_id,fed_on,trough) values (?,?,?,?,'EMPTY')",
                    a.farm(), lot.id(), lot.feed(), today.minusDays(d));
        String morning = assign(a, mai, lot.id(), "06:00");
        start(a, morning);
        feed(mai, morning, "EMPTY", 5, 0x336633, 0x88aa44);
        call(write(post("/work-tasks/" + morning + "/hand-in"), mai), null, 200);

        // From the next meal on, a bag more: six bags suggested, poured as suggested without a reason.
        String evening = assign(a, mai, lot.id(), "16:00");
        assertThat(call(as(get("/work-task-specs?taskIds=" + evening), mai), null, 200).get(0).path("rationBags").decimalValue())
                .isEqualByComparingTo("6");
        assertThat(jdbc.queryForObject("select bags from lot_feed_appetite where production_batch_id=?", Integer.class, lot.id())).isEqualTo(1);
        // The owner is told why.
        assertThat(jdbc.queryForObject("select count(*) from notifications where farm_id=? and recipient_user_id=? and title like '%thêm 1 bao%'",
                Integer.class, a.farm(), a.user())).isEqualTo(1);
    }

    @Test
    void eachCowOfABathIsPhotographedOnceAndTheWorkIsDoneWhenEveryCowIs() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        var lot = lotFedFromPlan(a, 2);
        var bath = Map.<String, Object>of("kind", "CARE", "title", "Tắm bò", "time", "09:00", "durationMinutes", 30,
                "fromDay", 1, "toDay", 1, "type", "bath");
        call(write(post("/production-batches/" + lot.id() + "/care-plan/edits"), a),
                Map.of("fromDay", 2, "toDay", 2, "task", bath, "newMethodName", "Vỗ béo · tắm"), 200);
        String task = assign(a, mai, lot.id(), "09:00");
        // The worker's app finds the place in the task's note: the lot's barn comes first.
        assertThat(call(as(get("/work-tasks/" + task), mai), null, 200).path("description").asText()).startsWith("Chuồng A · ");
        start(a, task);
        JsonNode cows = call(as(get("/work-tasks/" + task + "/targets"), mai), null, 200);
        assertThat(cows).hasSize(2);
        String first = cows.get(0).path("cattleId").asText(), second = cows.get(1).path("cattleId").asText();

        // A cow is done with its own photo, taken now; "Ổn" without one is refused. Looked back over, it takes one more.
        call(write(post("/work-tasks/" + task + "/targets/" + first), mai), Map.of("ok", true), 400);
        UUID shot = photo(mai, task, 0x112233);
        JsonNode spec = call(write(post("/work-tasks/" + task + "/targets/" + first + "/photos"), mai), Map.of("attachmentIds", List.of(shot)), 200);
        assertThat(spec.path("submitted").get(0).path("value")).hasSize(1);
        UUID more = photo(mai, task, 0x445566);
        spec = call(write(post("/work-tasks/" + task + "/targets/" + first + "/photos"), mai), Map.of("attachmentIds", List.of(more)), 200);
        assertThat(spec.path("submitted").get(0).path("value")).hasSize(2);
        assertThat(jdbc.queryForList("select distinct cattle_id from work_task_evidence_files where work_task_id=?::uuid", UUID.class, task))
                .containsExactly(UUID.fromString(first));
        // One of its photos taken off, it stays done; its last taken off, it is back to do; taken again, it is done.
        call(write(delete("/work-tasks/" + task + "/evidence-files/" + more), mai), null, 200);
        assertThat(call(as(get("/work-tasks/" + task + "/targets"), mai), null, 200).get(0).path("ok").asBoolean()).isTrue();
        call(write(delete("/work-tasks/" + task + "/evidence-files/" + shot), mai), null, 200);
        assertThat(call(as(get("/work-tasks/" + task + "/targets"), mai), null, 200).get(0).path("ok").asBoolean()).isFalse();
        shot = photo(mai, task, 0x778899);
        call(write(post("/work-tasks/" + task + "/targets/" + first + "/photos"), mai), Map.of("attachmentIds", List.of(shot)), 200);
        // One not found is skipped with why; then the work is handed in, each cow's photo with it.
        call(write(post("/work-tasks/" + task + "/targets/" + second), mai), Map.of("skipped", "NOT_FOUND", "note", "Bò ở chuồng cách ly"), 200);
        JsonNode done = call(as(get("/work-tasks/" + task + "/targets"), mai), null, 200);
        assertThat(done.get(0).path("ok").asBoolean()).isTrue();
        assertThat(done.get(1).path("skipped").asText()).isEqualTo("NOT_FOUND");
        JsonNode in = call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 200);
        assertThat(in.at("/review/state").asText()).isEqualTo("SUBMITTED");
        // The owner sees each cow's photo, named by the cow's ear tag.
        JsonNode photos = call(as(get("/work-tasks/" + task + "/evidence-files"), a), null, 200);
        assertThat(photos.get(0).path("files")).hasSize(1);
        assertThat(photos.get(0).path("cows").path(shot.toString()).asText()).isEqualTo(cows.get(0).path("code").asText());
    }

    @Test
    void aVaccinationTakesTheVialsLabelOnceThenEachCowWithItsOwnPhotos() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        var lot = lotFedFromPlan(a, 3);
        var shot = Map.<String, Object>of("kind", "CARE", "title", "Tiêm LMLM", "time", "09:00", "durationMinutes", 30,
                "fromDay", 1, "toDay", 1, "type", "vacc");
        call(write(post("/production-batches/" + lot.id() + "/care-plan/edits"), a),
                Map.of("fromDay", 2, "toDay", 2, "task", shot, "newMethodName", "Vỗ béo · tiêm"), 200);
        String task = assign(a, mai, lot.id(), "09:00");
        // The vial's label (photos), its batch, then each cow's photos: no ear tags to type.
        JsonNode spec = call(as(get("/work-task-specs?taskIds=" + task), mai), null, 200).get(0);
        assertThat(spec.path("evidence").findValuesAsText("kind")).containsExactly("cam", "doc", "cam");
        start(a, task);
        JsonNode cows = call(as(get("/work-tasks/" + task + "/targets"), mai), null, 200);
        assertThat(cows).hasSize(3);
        String first = cows.get(0).path("cattleId").asText(), second = cows.get(1).path("cattleId").asText(),
                third = cows.get(2).path("cattleId").asText();

        // The label: two photos of the vials, two batches.
        bind(mai, task, 0, photo(mai, task, 0x101010));
        bind(mai, task, 0, photo(mai, task, 0x202020));
        evidence(mai, task, 1, "LMLM-2611, LMLM-2614");
        // Each cow: one or more photos at once go to the cow's step, never to the label's.
        UUID one = photo(mai, task, 0x303030), two = photo(mai, task, 0x404040), three = photo(mai, task, 0x505050);
        call(write(post("/work-tasks/" + task + "/targets/" + first + "/photos"), mai), Map.of("attachmentIds", List.of(one, two)), 200);
        call(write(post("/work-tasks/" + task + "/targets/" + second + "/photos"), mai), Map.of("attachmentIds", List.of(three)), 200);
        call(write(post("/work-tasks/" + task + "/targets/" + third), mai), Map.of("skipped", "SICK", "note", "Đang sốt"), 200);

        // Looked back over: a photo taken off keeps its cow done while the cow has others, and one more joins them.
        call(write(delete("/work-tasks/" + task + "/evidence-files/" + one), mai), null, 200);
        assertThat(done(mai, task, first)).isTrue();
        UUID four = photo(mai, task, 0x606060);
        call(write(post("/work-tasks/" + task + "/targets/" + first + "/photos"), mai), Map.of("attachmentIds", List.of(four)), 200);
        // Its only photo taken off, the cow is to do again, and is taken again.
        call(write(delete("/work-tasks/" + task + "/evidence-files/" + three), mai), null, 200);
        assertThat(done(mai, task, second)).isFalse();
        UUID five = photo(mai, task, 0x707070);
        call(write(post("/work-tasks/" + task + "/targets/" + second + "/photos"), mai), Map.of("attachmentIds", List.of(five)), 200);
        // A cow skipped takes no photo.
        call(write(post("/work-tasks/" + task + "/targets/" + third + "/photos"), mai),
                Map.of("attachmentIds", List.of(photo(mai, task, 0x808080))), 409);

        JsonNode in =call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 200);
        assertThat(in.at("/review/state").asText()).isEqualTo("SUBMITTED");
        JsonNode photos = call(as(get("/work-tasks/" + task + "/evidence-files"), a), null, 200);
        JsonNode label = null, byCow = null;
        for (JsonNode s : photos) if (s.path("index").asInt() == 0) label = s; else if (s.path("index").asInt() == 2) byCow = s;
        assertThat(label.path("files")).hasSize(2);
        assertThat(label.path("cows").size()).isZero();
        assertThat(byCow.path("files")).hasSize(3);
        assertThat(byCow.path("cows").path(four.toString()).asText()).isEqualTo(cows.get(0).path("code").asText());
        assertThat(byCow.path("cows").path(five.toString()).asText()).isEqualTo(cows.get(1).path("code").asText());

        // Accepted: the two cows vaccinated are on record, the skipped one is not.
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        assertThat(jdbc.queryForList("select cattle_id::text from vaccinations_given where work_task_id=?::uuid", String.class, task))
                .containsExactlyInAnyOrder(first, second);
    }

    @Test
    void aWaterCheckTakesTheTroughAsFoundAndOnceFilledAndSoDoesOneReportedOnOnesOwn() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        var lot = lotFedFromPlan(a, 2);
        var water = Map.<String, Object>of("kind", "WATER", "title", "Máng nước", "time", "09:00", "durationMinutes", 15,
                "fromDay", 1, "toDay", 1, "type", "water");
        call(write(post("/production-batches/" + lot.id() + "/care-plan/edits"), a),
                Map.of("fromDay", 2, "toDay", 2, "task", water, "newMethodName", "Vỗ béo · máng"), 200);
        String task = assign(a, mai, lot.id(), "09:00");
        // The trough as found (photo, water left or gone), then again once filled: no tick to press.
        JsonNode spec = call(as(get("/work-task-specs?taskIds=" + task), mai), null, 200).get(0);
        assertThat(spec.path("evidence").findValuesAsText("kind")).containsExactly("cam", "trough", "cam");
        assertThat(spec.path("evidence").findValuesAsText("label"))
                .containsExactly("Ảnh máng trước khi châm", "Máng còn nước hay hết", "Ảnh máng sau khi châm");
        start(a, task);
        bind(mai, task, 0, photo(mai, task, 0x2266aa));
        evidence(mai, task, 1, "EMPTY");
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 400);
        bind(mai, task, 2, photo(mai, task, 0x2277bb));
        JsonNode in = call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 200);
        assertThat(in.at("/review/state").asText()).isEqualTo("ACCEPTED");

        // Reported on one's own: the same two, and the owner always looks at it.
        JsonNode own = call(write(post("/work-tasks/self-reports"), mai), Map.of("taskType", "water",
                "title", "Thay nước máng Chuồng A", "doneAt", clock.now().minusMinutes(10).withNano(0).toString(),
                "durationMinutes", 10, "items", List.of(Map.of("index", 1, "value", "LEFT"))), 201);
        assertThat(own.path("reviewLevel").asText()).isEqualTo("light");
        String mine = own.path("workTaskId").asText();
        bind(mai, mine, 0, photo(mai, mine, 0x3377bb));
        bind(mai, mine, 2, photo(mai, mine, 0x4488cc));
        assertThat(call(write(post("/work-tasks/" + mine + "/hand-in"), mai), Map.of(), 200).at("/review/state").asText())
                .isEqualTo("SUBMITTED");
    }

    boolean done(Actor who, String task, String cattle) throws Exception {
        for (JsonNode c : call(as(get("/work-tasks/" + task + "/targets"), who), null, 200))
            if (c.path("cattleId").asText().equals(cattle)) return !c.path("doneAt").isNull() && !c.path("doneAt").isMissingNode();
        throw new AssertionError("cow not on the task");
    }

    void feed(Actor who, String task, String trough, int bags, int troughColour, int bagsColour) throws Exception {
        bind(who, task, 0, photo(who, task, troughColour));
        evidence(who, task, 1, trough);
        evidence(who, task, 2, bags);
        bind(who, task, 3, photo(who, task, bagsColour));
    }

    // ---------------------------------------------------------------- when the work was done

    @Test
    void aHandInKeptWithoutSignalKeepsWhenTheWorkWasDoneEvenOnAPhoneWhoseClockIsOff() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        var lot = lotFedFromPlan(a, 5);
        String task = assign(a, mai, lot.id(), "06:00");
        start(a, task);
        feed(mai, task, "EMPTY", 5, 0x336633, 0x88aa44);
        // The phone runs an hour fast; by its clock Nộp was pressed an hour before it got signal (two hours ago).
        Instant now = clock.clock().instant();
        Instant phoneNow = now.plus(Duration.ofHours(1));
        Instant pressed = phoneNow.minus(Duration.ofHours(2));
        JsonNode in = call(write(post("/work-tasks/" + task + "/hand-in"), mai).header("X-Device-Time", phoneNow.toString()),
                Map.of("doneAt", pressed.toString()), 200);
        assertThat(in.at("/review/state").asText()).isEqualTo("ACCEPTED");
        assertThat(in.at("/review/doneAtSource").asText()).isEqualTo("DEVICE");

        var spec = jdbc.queryForMap("select done_at, done_at_source, handed_in_at, device_skew_ms from work_task_specs where work_task_id=?",
                UUID.fromString(task));
        LocalDateTime done = ((Timestamp) spec.get("done_at")).toLocalDateTime();
        assertThat(done).isCloseTo(local(now.minus(Duration.ofHours(2))), within(1, ChronoUnit.MINUTES));
        assertThat(((Timestamp) spec.get("handed_in_at")).toLocalDateTime()).isCloseTo(local(now), within(1, ChronoUnit.MINUTES));
        assertThat((Long) spec.get("device_skew_ms")).isCloseTo(-3_600_000L, within(60_000L));
        // The feeding is booked when it was done, not when the phone got signal.
        var fedAt = jdbc.queryForObject("select fed_at from daily_feed_logs where farm_id=?", Timestamp.class, a.farm());
        assertThat(fedAt.toLocalDateTime()).isEqualTo(done);
    }

    @Test
    void aDeviceTimeBeyondTheBoundsGivesWayToTheServersTime() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        var lot = lotFedFromPlan(a, 5);
        String task = assign(a, mai, lot.id(), "06:00");
        start(a, task);
        feed(mai, task, "EMPTY", 5, 0x336633, 0x88aa44);
        Instant now = clock.clock().instant();
        call(write(post("/work-tasks/" + task + "/hand-in"), mai).header("X-Device-Time", now.toString()),
                Map.of("doneAt", now.minus(Duration.ofDays(5)).toString()), 200);
        var spec = jdbc.queryForMap("select done_at, done_at_source from work_task_specs where work_task_id=?", UUID.fromString(task));
        assertThat(spec.get("done_at_source")).isEqualTo("SERVER");
        assertThat(((Timestamp) spec.get("done_at")).toLocalDateTime()).isCloseTo(local(now), within(1, ChronoUnit.MINUTES));
    }

    @Test
    void workDoneInTimeButHeardOfLateIsExcusedFromTheLatenessTheScanCharged() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        var lot = lotFedFromPlan(a, 5);
        String task = assign(a, mai, lot.id(), "06:00");
        start(a, task);
        LocalDateTime now = clock.now();
        jdbc.update("update work_tasks set scheduled_at=?, planned_starts_at=?, planned_ends_at=?, due_at=? where id=?",
                now.minusHours(6), now.minusHours(6), now.minusHours(5), now.minusHours(3), UUID.fromString(task));
        // Past its due time and not handed in: the scan charges Trễ.
        points.chargeLate(clock.now(), 1000);
        assertThat(jdbc.queryForObject("select count(*) from worker_points where work_task_id=? and kind='LATE_NORMAL'",
                Integer.class, UUID.fromString(task))).isEqualTo(1);
        feed(mai, task, "EMPTY", 5, 0x336633, 0x88aa44);
        // It was done four hours ago, an hour before its due time; the phone only now had signal.
        Instant instant = clock.clock().instant();
        call(write(post("/work-tasks/" + task + "/hand-in"), mai).header("X-Device-Time", instant.toString()),
                Map.of("doneAt", instant.minus(Duration.ofHours(4)).toString()), 200);
        assertThat(jdbc.queryForObject("select late_excuse_reason from work_task_specs where work_task_id=?", String.class,
                UUID.fromString(task))).isEqualTo("OFFLINE_ON_TIME");
        assertThat(jdbc.queryForObject("select coalesce(sum(points),0) from worker_points where work_task_id=? and kind in ('LATE_NORMAL','LATE_EXCUSED')",
                Integer.class, UUID.fromString(task))).isZero();
    }

    @Test
    void aFeedingDoneFarFromItsMealWaitsForTheOwnerWithTheTimesSaid() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        var lot = lotFedFromPlan(a, 5);
        String task = assign(a, mai, lot.id(), "06:00");
        // The meal was two days ago (beyond this suite's 24 h window): fed now, it is far from its time.
        jdbc.update("update work_task_specs set plan_date=plan_date-2 where work_task_id=?", UUID.fromString(task));
        // 06:00 two days ago is 1 day 18 h behind when the suite runs before 06:00, so the whole days depend on the hour.
        LocalDateTime meal = clock.now().toLocalDate().minusDays(2).atTime(6, 0);
        start(a, task);
        feed(mai, task, "EMPTY", 5, 0x336633, 0x88aa44);
        long daysBefore = Duration.between(meal, clock.now()).toDays();
        JsonNode in = call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 200);
        long daysAfter = Duration.between(meal, clock.now()).toDays();
        assertThat(in.at("/review/state").asText()).isEqualTo("SUBMITTED");
        JsonNode waiting = call(as(get("/work-task-reviews?state=SUBMITTED"), a), null, 200).get(0);
        var timing = waiting.path("checks").findParents("key").stream().filter(c -> c.path("key").asText().equals("TIMING")).findFirst();
        assertThat(timing).isPresent();
        assertThat(timing.get().path("result").asText()).isEqualTo("WARN");
        assertThat(timing.get().path("detail").asText()).contains("Làm lúc").contains("bữa 06:00")
                .containsAnyOf("trễ " + daysBefore + " ngày", "trễ " + daysAfter + " ngày");
    }

    @Test
    void anAcceptedTaskOpenedFromALinkComesFirstInTheDecidedList() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        var lot = lotFedFromPlan(a, 5);
        String first = assign(a, mai, lot.id(), "06:00");
        start(a, first);
        feed(mai, first, "EMPTY", 5, 0x336633, 0x88aa44);
        call(write(post("/work-tasks/" + first + "/hand-in"), mai), null, 200);
        String second = assign(a, mai, lot.id(), "16:00");
        start(a, second);
        feed(mai, second, "EMPTY", 5, 0x446644, 0x99bb55);
        call(write(post("/work-tasks/" + second + "/hand-in"), mai), null, 200);
        // Latest decision first, unless a task is asked for by id (a feed log's "Xem ảnh & việc").
        assertThat(call(as(get("/work-task-reviews?state=ACCEPTED"), a), null, 200).get(0).path("workTaskId").asText())
                .isEqualTo(second);
        assertThat(call(as(get("/work-task-reviews?state=ACCEPTED&include=" + first), a), null, 200).get(0)
                .path("workTaskId").asText()).isEqualTo(first);
    }

    LocalDateTime local(Instant at) {
        return LocalDateTime.ofInstant(at, clock.clock().getZone());
    }

    // ---------------------------------------------------------------- helpers

    record Lot(UUID id, UUID barn, UUID feed) {}

    /** A lot in one barn on a plan feeding at 06:00 and 16:00 a bag a head of a feed counted in 25 kg bags. */
    Lot lotFedFromPlan(Actor a, int heads) throws Exception {
        UUID feed = UUID.randomUUID();
        jdbc.update("insert into feed_types(id,farm_id,name,unit,kg_per_unit,reference_price,status) values (?,?,'Cám tăng trọng','bao',25,225000,'ACTIVE')", feed, a.farm());
        LocalDate start = clock.now().toLocalDate().minusDays(1);
        var feeding = Map.<String, Object>of("kind", "FEED", "title", "Cho ăn · khẩu phần A", "time", "06:00", "durationMinutes", 30,
                "fromDay", 1, "toDay", 40, "feedTypeId", feed.toString(), "quantity", 1, "unit", "bao/con");
        var evening = new java.util.HashMap<String, Object>(feeding);
        evening.put("time", "16:00");
        String template = call(write(post("/care-templates"), a), Map.of("name", "Vỗ béo", "lengthDays", 40,
                "phases", List.of(Map.of("name", "Cả kỳ", "fromDay", 1, "toDay", 40)), "tasks", List.of(feeding, evening)), 201).path("id").asText();
        UUID lot = UUID.fromString(call(write(post("/production-batches"), a), Map.of("name", "Lô T11", "startDate", start.toString()), 201)
                .path("id").asText());
        call(write(put("/production-batches/" + lot + "/care-plan"), a), Map.of("templateId", template, "startDate", start.toString()), 200);
        UUID barn = UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Chuồng A',20,'ACTIVE')", barn, a.farm());
        jdbc.update("update production_batches set barn_id=? where id=?", barn, lot);
        for (int i = 0; i < heads; i++) {
            String cow = call(write(post("/cattle"), a), Map.of("code", "A" + UUID.randomUUID().toString().substring(0, 8), "breed", "Lai Sind",
                    "sex", "MALE", "birthDate", "2024-01-01", "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000,
                    "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"), 201).path("id").asText();
            jdbc.update("update cattle set barn_id=?, production_batch_id=? where id=?", barn, lot, UUID.fromString(cow));
        }
        return new Lot(lot, barn, feed);
    }

    String assign(Actor a, Actor who, UUID lot, String time) throws Exception {
        JsonNode day = call(as(get("/care-plans/day?date=" + clock.now().toLocalDate()), a), null, 200);
        String slot = null;
        for (JsonNode i : day.path("items")) if (i.path("time").asText().startsWith(time)) slot = i.path("slot").asText();
        return call(write(post("/care-plans/day/assign"), a), Map.of("productionBatchId", lot, "date", clock.now().toLocalDate().toString(),
                "slot", slot, "membershipId", who.member()), 200).path("workTaskId").asText();
    }

    void start(Actor who, String task) throws Exception {
        long version = call(as(get("/work-tasks/" + task), who), null, 200).path("version").asLong();
        call(write(post("/work-tasks/" + task + "/start"), who), Map.of("expectedVersion", version), 200);
    }

    void evidence(Actor who, String task, int index, Object value) throws Exception {
        call(write(post("/work-tasks/" + task + "/evidence"), who), Map.of("items", List.of(Map.of("index", index, "value", value))), 200);
    }

    void bind(Actor who, String task, int index, UUID photo) throws Exception {
        call(write(post("/work-tasks/" + task + "/evidence-files"), who), Map.of("index", index, "attachmentIds", List.of(photo)), 200);
    }

    /** A scanned photo of one colour, uploaded for the task. */
    UUID photo(Actor who, String task, int rgb) throws Exception {
        var image = new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 3; x++) for (int y = 0; y < 2; y++) image.setRGB(x, y, rgb);
        var out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        byte[] bytes = out.toByteArray();
        UUID file = UUID.fromString(call(write(post("/attachments/uploads"), who), Map.of("purpose", "WORK_TASK_EVIDENCE",
                "parentId", task, "fileName", "mang.png", "declaredMediaType", "image/png", "expectedBytes", bytes.length), 201)
                .path("id").asText());
        mvc.perform(as(put("/attachments/{id}/content", file), who).contentType("image/png").content(bytes)).andExpect(status().isAccepted());
        UUID attempt = jdbc.queryForObject("SELECT id FROM attachment_upload_attempts WHERE attachment_id=?", UUID.class, file);
        assertThat(processing.process(file, attempt, jdbc.queryForObject("SELECT version FROM attachments WHERE id=?", Long.class, file))).isTrue();
        return file;
    }

    @AfterEach
    void cleanup() {
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            for (Actor a : actors) {
                for (String t : List.of("work_task_evidence_file_links", "work_task_evidence_files", "attachment_bindings",
                        "lot_feed_troughs", "lot_feed_appetite", "stock_receipt_orders", "inventory_movements", "medications"))
                    if (exists(t)) jdbc.update("delete from " + t + " where farm_id=?", a.farm());
                long held = jdbc.queryForObject("SELECT coalesce(sum(reserved_bytes),0) FROM attachments WHERE farm_id=?", Long.class, a.farm());
                jdbc.update("UPDATE attachment_capacity SET reserved_bytes=reserved_bytes-? WHERE scope='GLOBAL'", held);
                for (String t : List.of("attachment_command_receipts", "attachment_upload_attempts", "attachments", "attachment_capacity"))
                    jdbc.update("delete from " + t + " where farm_id=?", a.farm());
                jdbc.update("update production_batches set barn_id=null where farm_id=?", a.farm());
                jdbc.update("update work_tasks set time_slot_id=null,execution_round_id=null,planned_starts_at=null,planned_ends_at=null,timing_state='UNSCHEDULED' where farm_id=?", a.farm());
                for (String t : List.of("work_task_review_events", "work_task_specs", "work_time_slots", "work_time_plan_history", "work_time_plans",
                        "work_execution_rounds", "sync_change_logs", "sync_farm_counters", "notifications", "notification_deliveries", "notification_events", "operations_audit_logs",
                        "worker_points", "medication_doses", "work_tasks", "production_batch_care_plans", "care_templates", "farm_worker_barns", "feed_completeness_confirmations",
                        "batch_feed_revisions", "cattle_batch_memberships", "expense_records", "daily_feed_logs", "feeding_schedules", "cattle_command_receipts",
                        "cattle_audit_logs", "growth_records", "cattle_movement_records", "cattle_intake_records", "health_records", "cattle",
                        "barns", "production_batches", "feed_types", "farm_subscriptions"))
                    if (exists(t)) jdbc.update("delete from " + t + " where farm_id=?", a.farm());
            }
            for (Actor a : actors) jdbc.update("delete from notification_preferences where farm_membership_id=?", a.member());
            for (Actor a : actors) jdbc.update("delete from farm_memberships where farm_id=?", a.farm());
            for (Actor a : actors) jdbc.update("delete from farms where id=?", a.farm());
            for (Actor a : actors) jdbc.update("delete from users where id=?", a.user());
        });
        storage.reset();
    }

    boolean exists(String table) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass(?) is not null", Boolean.class, "feed_check_verify." + table));
    }

    Actor owner() throws Exception {
        String n = "fck_" + UUID.randomUUID().toString().replace("-", "");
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
        return new Actor(b.token(), a.farm(), b.user(), member);
    }

    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder r, Actor a) {
        return r.header("Authorization", "Bearer " + a.token()).header("X-Farm-Id", a.farm())
                .with(http -> { http.setRemoteAddr("feed_check_" + a.user()); return http; });
    }

    MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder r, Actor a) {
        return as(r, a).header("Idempotency-Key", UUID.randomUUID());
    }

    JsonNode call(MockHttpServletRequestBuilder r, Object body, int code) throws Exception {
        if (body != null) r.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(r).andExpect(status().is(code)).andReturn().getResponse().getContentAsString()).path("data");
    }
}
