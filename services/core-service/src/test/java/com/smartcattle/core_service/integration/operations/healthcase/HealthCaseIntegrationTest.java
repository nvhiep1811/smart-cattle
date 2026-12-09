package com.smartcattle.core_service.integration.operations.healthcase;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import static com.smartcattle.core_service.testsupport.catalog.LotFixtures.existingLot;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Sổ bệnh: a report on a healthy cow opens a case waiting for the owner; more reports join it; a treatment moves it to
 * being treated and keeps the cow from sale until the drug's withdrawal ends; only the owner decides and closes it; a
 * report soon after a recovery reopens the same case as a relapse.
 */
@SpringBootTest
@AutoConfigureMockMvc
class HealthCaseIntegrationTest {
    static final DateTimeFormatter LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired OperationsClock clock;
    record Actor(String token, UUID farm, UUID user, UUID member) { }

    @Test
    void aReportOpensACaseThatWaitsForTheOwnerAndMoreReportsJoinIt() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        String cow = cow(a);
        String at = clock.now().minusMinutes(10).format(LOCAL);
        report(mai, cow, at, "MODERATE", "Ho, chảy nước mũi");

        JsonNode open = call(as(get("/health-cases"), a), null, 200);
        assertThat(open).hasSize(1);
        JsonNode c = open.get(0);
        assertThat(c.path("status").asText()).isEqualTo("SUSPECTED");
        assertThat(c.path("source").asText()).isEqualTo("WORKER");
        assertThat(c.path("decideBy").asText()).isEqualTo(java.time.LocalDateTime.parse(at, LOCAL).plusHours(2).format(LOCAL));
        assertThat(c.path("lastSymptoms").asText()).isEqualTo("Ho, chảy nước mũi");

        report(mai, cow, clock.now().minusMinutes(5).format(LOCAL), "SEVERE", "Sốt cao, thở nhanh");
        JsonNode again = call(as(get("/health-cases"), a), null, 200);
        assertThat(again).hasSize(1);
        assertThat(again.get(0).path("severity").asText()).isEqualTo("SEVERE");
        assertThat(again.get(0).path("reports").asInt()).isEqualTo(2);

        JsonNode detail = call(as(get("/health-cases/" + c.path("id").asText()), a), null, 200);
        assertThat(detail.path("log").findValuesAsText("kind")).containsExactly("OPENED", "REPORT", "REPORT");
        // Workers report; the book is the owner's.
        call(as(get("/health-cases"), mai), null, 403);
    }

    @Test
    void theOwnerDecidesTreatmentKeepsTheCowFromSaleAndARecoveryCanRelapse() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        String cow = cow(a);
        report(mai, cow, clock.now().minusHours(3).format(LOCAL), "MILD", "Ăn chậm");
        JsonNode c = call(as(get("/health-cases"), a), null, 200).get(0);
        String id = c.path("id").asText();

        // Not sick needs a reason; a stale version is refused.
        decide(a, id, Map.of("action", "NOT_SICK", "expectedVersion", c.path("version").asLong()), 400);
        decide(a, id, Map.of("action", "WATCH", "expectedVersion", c.path("version").asLong() + 7), 409);
        JsonNode watched = decide(a, id, Map.of("action", "WATCH", "diagnosis", "Viêm phổi nhẹ",
                "expectedVersion", c.path("version").asLong()), 200);
        assertThat(watched.at("/summary/status").asText()).isEqualTo("MONITORING");
        assertThat(watched.at("/summary/diagnosis").asText()).isEqualTo("Viêm phổi nhẹ");
        decide(mai, id, Map.of("action", "TREAT", "expectedVersion", watched.at("/summary/version").asLong()), 403);

        // A drug with 21 days' withdrawal is given: the case is being treated and the cow cannot be sold until then.
        String drug = call(write(post("/medications"), a), Map.of("name", "Oxytetracycline", "dosageForm", "Tiêm",
                "unit", "ml", "basicInstructions", "Tiêm bắp", "withdrawalPeriodDays", 21, "referencePrice", 1500), 201)
                .path("id").asText();
        String given = clock.now().minusHours(1).format(LOCAL);
        call(write(post("/treatment-records"), mai), Map.of("cattleId", cow, "medicationId", drug,
                "conditionDescription", "Viêm phổi", "dosage", "10 ml", "startedAt", given, "quantityUsed", 10), 201);
        JsonNode treating = call(as(get("/health-cases/" + id), a), null, 200).path("summary");
        assertThat(treating.path("status").asText()).isEqualTo("TREATING");
        assertThat(treating.path("treatments").asInt()).isEqualTo(1);
        assertThat(treating.path("withdrawalUntil").asText()).isEqualTo(clock.now().minusHours(1).toLocalDate().plusDays(21).toString());

        JsonNode closed = decide(a, id, Map.of("action", "RECOVERED", "expectedVersion", treating.path("version").asLong()), 200);
        assertThat(closed.at("/summary/status").asText()).isEqualTo("CLOSED");
        assertThat(closed.at("/summary/outcome").asText()).isEqualTo("RECOVERED");
        assertThat(call(as(get("/health-cases"), a), null, 200)).isEmpty();
        assertThat(call(as(get("/health-cases?view=CLOSED"), a), null, 200).get(0).path("id").asText()).isEqualTo(id);
        decide(a, id, Map.of("action", "TREAT", "expectedVersion", closed.at("/summary/version").asLong()), 409);

        // Sick again within 30 days: the same case reopens as a relapse.
        report(mai, cow, clock.now().format(LOCAL), "MODERATE", "Ho lại");
        JsonNode relapse = call(as(get("/health-cases"), a), null, 200).get(0);
        assertThat(relapse.path("id").asText()).isEqualTo(id);
        assertThat(relapse.path("status").asText()).isEqualTo("SUSPECTED");
        assertThat(relapse.path("relapseCount").asInt()).isEqualTo(1);
    }

    @Test
    void anOldCaseThatLookedTheSameIsSuggestedWithItsDiagnosis() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        String first = cow(a), second = cow(a), other = cow(a);
        report(mai, first, clock.now().minusDays(9).format(LOCAL), "MODERATE", "Sốt, ho, chảy nước mũi");
        JsonNode old = call(as(get("/health-cases"), a), null, 200).get(0);
        JsonNode watched = decide(a, old.path("id").asText(), Map.of("action", "WATCH", "diagnosis", "Viêm phổi",
                "expectedVersion", old.path("version").asLong()), 200);
        decide(a, old.path("id").asText(), Map.of("action", "RECOVERED", "expectedVersion", watched.at("/summary/version").asLong()), 200);
        report(mai, other, clock.now().minusDays(2).format(LOCAL), "MILD", "Tiêu chảy nhẹ");
        report(mai, second, clock.now().minusMinutes(30).format(LOCAL), "SEVERE", "Sốt cao, thở nhanh, bỏ ăn");
        String now = null;
        for (JsonNode c : call(as(get("/health-cases"), a), null, 200))
            if (c.path("lastSymptoms").asText().startsWith("Sốt cao")) now = c.path("id").asText();

        JsonNode similar = call(as(get("/health-cases/" + now + "/similar"), a), null, 200);
        assertThat(similar.path("cases")).hasSize(1);
        JsonNode match = similar.path("cases").get(0);
        assertThat(match.path("id").asText()).isEqualTo(old.path("id").asText());
        assertThat(match.path("diagnosis").asText()).isEqualTo("Viêm phổi");
        assertThat(match.path("outcome").asText()).isEqualTo("RECOVERED");
        assertThat(match.path("percent").asInt()).isBetween(1, 100);
        assertThat(match.path("reasons").get(0).asText()).isEqualTo("Cùng triệu chứng: sốt, hô hấp");
        assertThat(similar.path("commonDiagnosis").asText()).isEqualTo("Viêm phổi");
        call(as(get("/health-cases/" + now + "/similar"), mai), null, 403);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aWorkerPullsOutAContagiousCowAtOnceAndTheFieldSeesItsState(boolean dedicatedBarn) throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID barnA = barn(a, "Chuồng A", "FATTENING"), isolation = barn(a, "Chuồng tách bò", dedicatedBarn ? "ISOLATION" : "FATTENING");
        UUID lot = existingLot(jdbc, a.farm(), "Lô T11", clock.now().toLocalDate().minusDays(20).toString());
        String cow = cow(a), other = cow(a), third = cow(a);
        for (String c : List.of(cow, other, third))
            jdbc.update("update cattle set barn_id=?, production_batch_id=? where id=?::uuid", barnA, lot, c);
        String at = clock.now().minusMinutes(5).format(LOCAL);

        // Nodules and 40.2 °C: pulled out now, moved to the isolation barn by the reporter, without waiting.
        call(write(post("/health-records"), mai), sign(cow, at, List.of("SKIN_NODULES", "NOT_EATING"),
                Map.of("mode", "MOVED", "toBarnId", isolation)), 201);
        JsonNode moved = call(as(get("/cattle/" + cow), a), null, 200);
        assertThat(moved.path("barnId").asText()).isEqualTo(isolation.toString());
        assertThat(moved.path("productionBatchId").asText()).isEqualTo(lot.toString());
        assertThat(jdbc.queryForObject("select count(*) from lot_barns where farm_id=? and barn_id=?",
                Long.class, a.farm(), isolation)).isZero();
        JsonNode c = call(as(get("/health-cases"), a), null, 200).get(0);
        assertThat(c.path("severity").asText()).isEqualTo("SEVERE");
        assertThat(c.path("contagious").asBoolean()).isTrue();
        assertThat(c.path("isolated").asBoolean()).isTrue();
        // Severe: 30 minutes from when it was seen (the time sent, not the clock read again).
        assertThat(c.path("decideBy").asText()).isEqualTo(java.time.LocalDateTime.parse(at, LOCAL).plusMinutes(30).format(LOCAL));
        assertThat(call(as(get("/health-cases/" + c.path("id").asText()), a), null, 200).path("log").findValuesAsText("kind"))
                .contains("SEPARATED");

        // An ordinary occupied barn cannot be borrowed for isolation.
        call(write(post("/health-records"), mai), sign(other, at, List.of("SKIN_NODULES"),
                Map.of("mode", "MOVED", "toBarnId", barnA)), 400);
        // A cough at 38.8 °C is only noted: nothing to separate.
        var cough = sign(other, at, List.of("COUGH"), Map.of("mode", "IN_PLACE"));
        cough.put("temperature", 38.8);
        call(write(post("/health-records"), mai), cough, 400);
        call(write(post("/health-records"), mai), sign(other, at, List.of("MOUTH_SORES"), Map.of("mode", "IN_PLACE")), 201);
        call(write(post("/health-records"), mai), sign(third, at, List.of("COUGH"), null), 201);

        // The field app reads each cow's state.
        JsonNode states = call(as(get("/health-cases/states"), mai), null, 200);
        assertThat(states).hasSize(3);
        for (JsonNode st : states) {
            String id = st.path("cattleId").asText();
            assertThat(st.path("status").asText()).isEqualTo("SUSPECTED");
            assertThat(st.path("isolated").asBoolean()).isEqualTo(id.equals(cow));
            assertThat(st.path("separatedInPlace").asBoolean()).isEqualTo(id.equals(other));
        }
    }

    @Test
    void aProtocolTurnsIntoTheDaysWorkAndTheDoneWorkIntoTheCaseRecord() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        String cow = cow(a);
        call(write(post("/cattle/" + cow + "/growth-records"), a), Map.of("measuredAt", clock.now().minusDays(1).format(LOCAL),
                "weightKg", 300), 201);
        String drug = call(write(post("/medications"), a), Map.of("name", "Oxytetracycline", "dosageForm", "Tiêm", "unit", "ml",
                "basicInstructions", "Tiêm bắp", "withdrawalPeriodDays", 21, "referencePrice", 1500), 201).path("id").asText();
        var shot = new HashMap<String, Object>(Map.of("kind", "CARE", "type", "treat", "title", "Tiêm kháng sinh", "time", "07:00",
                "durationMinutes", 15, "fromDay", 1, "toDay", 3, "quantity", 1, "unit", "ml/10kg", "medicationId", drug));
        var temp = Map.<String, Object>of("kind", "CARE", "type", "readings", "title", "Cập nhật thông số", "time", "16:00", "durationMinutes", 10,
                "fromDay", 1, "toDay", 7);
        String protocol = call(write(post("/care-templates"), a), Map.of("name", "Viêm phổi 7 ngày", "lengthDays", 7, "scope", "CATTLE",
                "phases", List.of(Map.of("name", "Điều trị", "fromDay", 1, "toDay", 7)), "tasks", List.of(shot, temp),
                "protocol", Map.of("disease", "Viêm phổi", "signs", List.of("COUGH"), "assessDay", 5, "contagious", false)), 201)
                .path("id").asText();
        String lotMethod = call(write(post("/care-templates"), a), Map.of("name", "Vỗ béo", "lengthDays", 7,
                "phases", List.of(Map.of("name", "Cả kỳ", "fromDay", 1, "toDay", 7)), "tasks", List.of()), 201).path("id").asText();
        report(mai, cow, clock.now().minusMinutes(20).format(LOCAL), "MODERATE", "Ho, chảy nước mũi");
        JsonNode c = call(as(get("/health-cases"), a), null, 200).get(0);
        String id = c.path("id").asText(), today = clock.now().toLocalDate().toString();

        // Only a treatment protocol, only by the owner.
        call(write(post("/health-cases/" + id + "/plan"), a), Map.of("templateId", lotMethod, "startDate", today,
                "expectedVersion", c.path("version").asLong()), 400);
        call(write(post("/health-cases/" + id + "/plan"), mai), Map.of("templateId", protocol, "startDate", today,
                "expectedVersion", c.path("version").asLong()), 403);
        JsonNode applied = call(write(post("/health-cases/" + id + "/plan"), a), Map.of("templateId", protocol, "startDate", today,
                "expectedVersion", c.path("version").asLong()), 200);
        assertThat(applied.at("/summary/status").asText()).isEqualTo("TREATING");
        assertThat(applied.at("/summary/diagnosis").asText()).isEqualTo("Viêm phổi");
        assertThat(applied.at("/summary/planName").asText()).isEqualTo("Viêm phổi 7 ngày");
        assertThat(applied.at("/summary/assessDay").asInt()).isEqualTo(5);

        // Today's work of the case: the shot dosed by weight (1 ml per 10 kg of 300 kg), the cow's Cập nhật thông số.
        JsonNode day = call(as(get("/health-cases/" + id + "/day?date=" + today), a), null, 200);
        assertThat(day.findValuesAsText("title")).containsExactly("Tiêm kháng sinh", "Cập nhật thông số");
        JsonNode dose = day.get(0);
        assertThat(dose.path("quantity").decimalValue()).isEqualByComparingTo("30");
        assertThat(dose.path("unit").asText()).isEqualTo("ml");
        JsonNode given = call(write(post("/health-cases/" + id + "/assign"), a), Map.of("date", today, "slot", dose.path("slot").asText(),
                "membershipId", mai.member()), 200);
        String task = given.path("workTaskId").asText();
        call(write(post("/health-cases/" + id + "/assign"), a), Map.of("date", today, "slot", dose.path("slot").asText(),
                "membershipId", mai.member()), 409);

        // The worker does it: ear tag and the dose given; handed in, it is accepted and goes into the case.
        JsonNode spec = call(as(get("/work-task-specs?taskIds=" + task), mai), null, 200).get(0);
        assertThat(spec.path("taskType").asText()).isEqualTo("treat");
        long version = call(as(get("/work-tasks/" + task), a), null, 200).path("version").asLong();
        call(write(post("/work-tasks/" + task + "/start"), a), Map.of("expectedVersion", version), 200);
        String code = call(as(get("/cattle/" + cow), a), null, 200).path("code").asText();
        call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 0, "value", List.of(code)),
                Map.of("index", 1, "value", 30))), 200);
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 200);
        JsonNode after = call(as(get("/health-cases/" + id), a), null, 200);
        assertThat(after.at("/summary/treatments").asInt()).isEqualTo(1);
        assertThat(after.at("/summary/withdrawalUntil").asText()).isEqualTo(clock.now().toLocalDate().plusDays(21).toString());
        assertThat(after.path("log").findValuesAsText("title")).contains("Oxytetracycline");
        assertThat(call(as(get("/health-cases/" + id + "/day?date=" + today), a), null, 200).get(0).path("status").asText())
                .isEqualTo("COMPLETED");
    }

    @Test
    void endingAPlanCancelsItsWorkNotStartedAndWaitsForWorkUnderWay() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        String cow = cow(a);
        String drug = call(write(post("/medications"), a), Map.of("name", "Oxytetracycline", "dosageForm", "Tiêm", "unit", "ml",
                "basicInstructions", "Tiêm bắp", "withdrawalPeriodDays", 21, "referencePrice", 1500), 201).path("id").asText();
        var shot = Map.<String, Object>of("kind", "CARE", "type", "treat", "title", "Tiêm kháng sinh", "time", "07:00",
                "durationMinutes", 15, "fromDay", 1, "toDay", 3, "quantity", 10, "unit", "ml", "medicationId", drug);
        var temp = Map.<String, Object>of("kind", "CARE", "type", "readings", "title", "Cập nhật thông số", "time", "16:00", "durationMinutes", 10,
                "fromDay", 1, "toDay", 7);
        String protocol = call(write(post("/care-templates"), a), Map.of("name", "Viêm phổi 7 ngày", "lengthDays", 7, "scope", "CATTLE",
                "phases", List.of(Map.of("name", "Điều trị", "fromDay", 1, "toDay", 7)), "tasks", List.of(shot, temp),
                "protocol", Map.of("disease", "Viêm phổi", "signs", List.of("COUGH"), "assessDay", 5, "contagious", false)), 201)
                .path("id").asText();
        report(mai, cow, clock.now().minusMinutes(20).format(LOCAL), "MODERATE", "Ho, chảy nước mũi");
        String id = call(as(get("/health-cases"), a), null, 200).get(0).path("id").asText(), today = clock.now().toLocalDate().toString();
        long v = call(write(post("/health-cases/" + id + "/plan"), a), Map.of("templateId", protocol, "startDate", today,
                "expectedVersion", call(as(get("/health-cases/" + id), a), null, 200).at("/summary/version").asLong()), 200)
                .at("/summary/version").asLong();
        JsonNode day = call(as(get("/health-cases/" + id + "/day?date=" + today), a), null, 200);
        String shotTask = call(write(post("/health-cases/" + id + "/assign"), a), Map.of("date", today,
                "slot", day.get(0).path("slot").asText(), "membershipId", mai.member()), 200).path("workTaskId").asText();
        String tempTask = call(write(post("/health-cases/" + id + "/assign"), a), Map.of("date", today,
                "slot", day.get(1).path("slot").asText(), "membershipId", mai.member()), 200).path("workTaskId").asText();
        // The protocol's Cập nhật thông số is the case's cow's, one ticket for it.
        assertThat(call(as(get("/work-task-specs?taskIds=" + tempTask), a), null, 200).get(0).path("taskType").asText()).isEqualTo("readings");
        assertThat(call(as(get("/work-tasks/" + tempTask + "/targets"), a), null, 200).findValuesAsText("cattleId")).containsExactly(cow);
        call(write(post("/work-tasks/" + shotTask + "/start"), a), Map.of("expectedVersion",
                call(as(get("/work-tasks/" + shotTask), a), null, 200).path("version").asLong()), 200);

        // A shot under way is not dropped: neither a new round nor closing the case until it is done.
        call(write(post("/health-cases/" + id + "/plan"), a), Map.of("templateId", protocol, "startDate", today, "expectedVersion", v), 409);
        decide(a, id, Map.of("action", "RECOVERED", "expectedVersion", v), 409);
        String code = call(as(get("/cattle/" + cow), a), null, 200).path("code").asText();
        call(write(post("/work-tasks/" + shotTask + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 0, "value", List.of(code)),
                Map.of("index", 1, "value", 10))), 200);
        call(write(post("/work-tasks/" + shotTask + "/hand-in"), mai), null, 200);
        v = call(as(get("/health-cases/" + id), a), null, 200).at("/summary/version").asLong();

        // Closed: the readings not yet started are cancelled, the plan ends, and no case opens again by itself.
        decide(a, id, Map.of("action", "RECOVERED", "expectedVersion", v), 200);
        assertThat(call(as(get("/work-tasks/" + tempTask), a), null, 200).path("status").asText()).isEqualTo("CANCELLED");
        assertThat(call(as(get("/work-tasks/" + shotTask), a), null, 200).path("status").asText()).isEqualTo("COMPLETED");
        assertThat(call(as(get("/health-cases/" + id + "/day?date=" + today), a), null, 200)).isEmpty();
        assertThat(call(as(get("/health-cases"), a), null, 200)).isEmpty();

        // A relapse reopens the case without the old plan: the owner chooses again.
        report(mai, cow, clock.now().format(LOCAL), "MODERATE", "Ho lại");
        JsonNode relapse = call(as(get("/health-cases"), a), null, 200).get(0);
        assertThat(relapse.path("id").asText()).isEqualTo(id);
        assertThat(relapse.path("planName").isNull() || relapse.path("planName").isMissingNode()).isTrue();
        assertThat(call(as(get("/health-cases/" + id + "/day?date=" + today), a), null, 200)).isEmpty();
    }

    @Test
    void theDaysTreatmentWorkWaitsInTheDaysWorkWithTheCowsCaretakerSuggested() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        Actor lan = worker(a);
        UUID isolation = barn(a, "Chuồng cách ly", "ISOLATION");
        // The isolation barn has no lot of its own: the cow keeps its lot, and the lot's keeper looks after it there.
        jdbc.update("insert into farm_worker_barns(farm_id,membership_id,barn_id) values (?,?,?)", a.farm(), lan.member(), isolation);
        String cow = cow(a);
        UUID lot = existingLot(jdbc, a.farm(), "Lô điều trị", clock.now().toLocalDate().minusDays(10).toString());
        keeps(a, lot, mai);
        jdbc.update("update cattle set barn_id=?, production_batch_id=? where id=?::uuid", isolation, lot, cow);
        String drug = call(write(post("/medications"), a), Map.of("name", "Oxytetracycline", "dosageForm", "Tiêm", "unit", "ml",
                "basicInstructions", "Tiêm bắp", "withdrawalPeriodDays", 21, "referencePrice", 1500), 201).path("id").asText();
        var shot = Map.<String, Object>of("kind", "CARE", "type", "treat", "title", "Tiêm kháng sinh", "time", "07:00",
                "durationMinutes", 15, "fromDay", 1, "toDay", 3, "quantity", 10, "unit", "ml", "medicationId", drug);
        String protocol = call(write(post("/care-templates"), a), Map.of("name", "Viêm phổi 7 ngày", "lengthDays", 7, "scope", "CATTLE",
                "phases", List.of(Map.of("name", "Điều trị", "fromDay", 1, "toDay", 7)), "tasks", List.of(shot),
                "protocol", Map.of("disease", "Viêm phổi", "signs", List.of("COUGH"), "assessDay", 5, "contagious", false)), 201)
                .path("id").asText();
        report(mai, cow, clock.now().minusMinutes(20).format(LOCAL), "MODERATE", "Ho, chảy nước mũi");
        String id = call(as(get("/health-cases"), a), null, 200).get(0).path("id").asText(), today = clock.now().toLocalDate().toString();
        // Before a protocol there is nothing to hand out.
        assertThat(call(as(get("/health-cases/work?date=" + today), a), null, 200)).isEmpty();
        call(write(post("/health-cases/" + id + "/plan"), a), Map.of("templateId", protocol, "startDate", today,
                "expectedVersion", call(as(get("/health-cases/" + id), a), null, 200).at("/summary/version").asLong()), 200);

        // Today's shot of every treated cow, with the cow, its dose and what to hand in; suggested to its lot's keeper.
        JsonNode work = call(as(get("/health-cases/work?date=" + today), a), null, 200);
        assertThat(work).hasSize(1);
        JsonNode item = work.get(0);
        assertThat(item.path("caseId").asText()).isEqualTo(id);
        assertThat(item.path("cattleCode").asText()).isEqualTo(call(as(get("/cattle/" + cow), a), null, 200).path("code").asText());
        assertThat(item.path("barnName").asText()).isEqualTo("Chuồng cách ly");
        assertThat(item.path("planName").asText()).isEqualTo("Viêm phổi 7 ngày");
        assertThat(item.path("title").asText()).isEqualTo("Tiêm kháng sinh");
        assertThat(item.path("day").asInt()).isEqualTo(1);
        assertThat(item.path("quantity").decimalValue()).isEqualByComparingTo("10");
        assertThat(item.path("medicationName").asText()).isEqualTo("Oxytetracycline");
        assertThat(item.path("evidence").findValuesAsText("kind")).containsExactly("tag", "num", "cam");
        assertThat(item.path("suggestedMembershipId").asText()).isEqualTo(mai.member().toString());
        assertThat(item.path("workTaskId").isNull()).isTrue();
        call(as(get("/health-cases/work?date=" + today), mai), null, 403);

        // Handed out (from either board), it shows who has it.
        call(write(post("/health-cases/" + id + "/assign"), a), Map.of("date", today, "slot", item.path("slot").asText(),
                "membershipId", mai.member()), 200);
        JsonNode given = call(as(get("/health-cases/work?date=" + today), a), null, 200).get(0);
        assertThat(given.path("workTaskId").isNull()).isFalse();
        assertThat(given.path("assignedMembershipId").asText()).isEqualTo(mai.member().toString());
        assertThat(given.path("status").asText()).isEqualTo("PLANNED");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aRecoveredCowInIsolationGoesBackToItsLotsBarnOnceTheWorkerWalksItBack(boolean dedicatedBarn) throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID barnA = barn(a, "Chuồng A", "FATTENING"), isolation = barn(a, "Chuồng tách bò", dedicatedBarn ? "ISOLATION" : "FATTENING");
        UUID lot = existingLot(jdbc, a.farm(), "Lô T11", clock.now().toLocalDate().minusDays(20).toString());
        jdbc.update("update production_batches set barn_id=? where id=?", barnA, lot);
        String cow = cow(a);
        jdbc.update("update cattle set barn_id=?, production_batch_id=? where id=?::uuid", barnA, lot, cow);
        call(write(post("/health-records"), mai), sign(cow, clock.now().minusHours(2).format(LOCAL), List.of("DOWN"),
                Map.of("mode", "MOVED", "toBarnId", isolation)), 201);
        JsonNode c = call(as(get("/health-cases"), a), null, 200).get(0);
        String id = c.path("id").asText(), at = clock.now().plusMinutes(10).withNano(0).format(LOCAL);
        var back = Map.<String, Object>of("toBarnId", barnA, "at", at, "membershipId", mai.member());
        // Still sick: it stays where it is.
        call(write(post("/health-cases/" + id + "/return"), a), back, 409);
        long v = decide(a, id, Map.of("action", "WATCH", "expectedVersion", c.path("version").asLong()), 200).at("/summary/version").asLong();
        assertThat(casesPoints(a, isolation, cow)).isLessThan(20);
        JsonNode closed = decide(a, id, Map.of("action", "RECOVERED", "expectedVersion", v), 200);
        // Recovered: no longer a sickness being followed, though its reports stay in the history.
        assertThat(casesPoints(a, isolation, cow)).isEqualTo(20);

        // Recovered but still in isolation: walking it back to its lot's barn is handed at once to Mai, who pulled it out.
        assertThat(closed.at("/summary/isolated").asBoolean()).isTrue();
        assertThat(closed.at("/summary/homeBarnName").asText()).isEqualTo("Chuồng A");
        String task = closed.at("/summary/returnTaskId").asText();
        assertThat(closed.at("/summary/returnStatus").asText()).isEqualTo("PLANNED");
        assertThat(closed.path("log").findValuesAsText("kind")).contains("RETURN");
        JsonNode walk = call(as(get("/work-tasks/" + task), a), null, 200);
        assertThat(walk.path("assignedMembershipId").asText()).isEqualTo(mai.member().toString());
        // Worded like every other move: "Chuyển <code> sang <barn>", from where and why under it.
        assertThat(walk.path("title").asText()).startsWith("Chuyển ").endsWith(" sang Chuồng A");
        assertThat(walk.path("description").asText()).startsWith("Từ ").contains("Khỏi bệnh");
        JsonNode state = call(as(get("/health-cases/states"), mai), null, 200).get(0);
        assertThat(state.path("status").asText()).isEqualTo("CLOSED");
        assertThat(state.path("isolated").asBoolean()).isTrue();
        assertThat(state.path("homeBarnName").asText()).isEqualTo("Chuồng A");

        // Handed out once: the owner cannot give it again, nor anyone but the owner.
        call(write(post("/health-cases/" + id + "/return"), mai), back, 403);
        call(write(post("/health-cases/" + id + "/return"), a), back, 409);
        assertThat(call(as(get("/cattle/" + cow), a), null, 200).path("barnId").asText()).isEqualTo(isolation.toString());

        // Mai walks it back: the ear tag handed in, the cow is in Chuồng A again and no longer in the field's list.
        JsonNode spec = call(as(get("/work-task-specs?taskIds=" + task), mai), null, 200).get(0);
        assertThat(spec.path("taskType").asText()).isEqualTo("move");
        call(write(post("/work-tasks/" + task + "/start"), mai), Map.of("expectedVersion",
                call(as(get("/work-tasks/" + task), a), null, 200).path("version").asLong()), 200);
        String code = call(as(get("/cattle/" + cow), a), null, 200).path("code").asText();
        call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 0, "value", List.of(code)))), 200);
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 200);
        // Walked back and handed in, it waits for the owner: still in isolation on the record, Chuồng A in Mai's app.
        assertThat(call(as(get("/cattle/" + cow), a), null, 200).path("barnId").asText()).isEqualTo(isolation.toString());
        assertThat(call(as(get("/health-cases/" + id), a), null, 200).at("/summary/returnReview").asText()).isEqualTo("SUBMITTED");
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        JsonNode home = call(as(get("/cattle/" + cow), a), null, 200);
        assertThat(home.path("barnId").asText()).isEqualTo(barnA.toString());
        assertThat(home.path("productionBatchId").asText()).isEqualTo(lot.toString());
        JsonNode after = call(as(get("/health-cases/" + id), a), null, 200);
        assertThat(after.at("/summary/isolated").asBoolean()).isFalse();
        assertThat(after.path("log").findValuesAsText("kind")).contains("RETURNED");
        assertThat(call(as(get("/health-cases/states"), mai), null, 200)).isEmpty();
    }

    @Test
    void aRecoveredCowNobodyPulledIsWalkedBackByItsLotsKeeper() throws Exception {
        Actor a = owner();
        Actor mai = worker(a), lan = worker(a);
        UUID barnA = barn(a, "Chuồng A", "FATTENING"), isolation = barn(a, "Chuồng cách ly", "ISOLATION");
        UUID lot = existingLot(jdbc, a.farm(), "Lô T11", clock.now().toLocalDate().minusDays(20).toString());
        jdbc.update("update production_batches set barn_id=? where id=?", barnA, lot);
        keeps(a, lot, lan);
        // Mai was once given Chuồng A, but Lan keeps its lot now.
        jdbc.update("insert into farm_worker_barns(farm_id,membership_id,barn_id) values (?,?,?)", a.farm(), mai.member(), barnA);
        String cow = cow(a);
        // In isolation with nobody recorded pulling it there.
        jdbc.update("update cattle set barn_id=?, production_batch_id=? where id=?::uuid", isolation, lot, cow);
        report(mai, cow, clock.now().minusHours(2).format(LOCAL), "MODERATE", "Bỏ ăn");
        JsonNode c = call(as(get("/health-cases"), a), null, 200).get(0);
        String id = c.path("id").asText();
        long v = decide(a, id, Map.of("action", "WATCH", "expectedVersion", c.path("version").asLong()), 200).at("/summary/version").asLong();
        JsonNode closed = decide(a, id, Map.of("action", "RECOVERED", "expectedVersion", v), 200);

        String task = closed.at("/summary/returnTaskId").asText();
        assertThat(task).isNotBlank();
        assertThat(call(as(get("/work-tasks/" + task), a), null, 200).path("assignedMembershipId").asText()).isEqualTo(lan.member().toString());
    }

    @Test
    void aCowFoundNotSickGoesBackWhereItWasPulledFromAndItsReportNoLongerCounts() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID barnB = barn(a, "Chuồng B", "FATTENING"), isolation = barn(a, "Chuồng cách ly", "ISOLATION");
        String cow = cow(a);
        jdbc.update("update cattle set barn_id=? where id=?::uuid", barnB, cow);
        var report = sign(cow, clock.now().minusHours(1).format(LOCAL), List.of("DOWN"), Map.of("mode", "MOVED", "toBarnId", isolation));
        report.put("severity", "SEVERE");
        call(write(post("/health-records"), mai), report, 201);
        assertThat(casesPoints(a, isolation, cow)).isZero();
        JsonNode c = call(as(get("/health-cases"), a), null, 200).get(0);

        JsonNode closed = decide(a, c.path("id").asText(), Map.of("action", "NOT_SICK", "note", "Khám lại ăn uống bình thường",
                "expectedVersion", c.path("version").asLong()), 200);

        // No lot: back to the barn Mai pulled it from, walked by Mai.
        String task = closed.at("/summary/returnTaskId").asText();
        JsonNode walk = call(as(get("/work-tasks/" + task), a), null, 200);
        assertThat(walk.path("assignedMembershipId").asText()).isEqualTo(mai.member().toString());
        assertThat(walk.path("title").asText()).endsWith(" sang Chuồng B");
        // The report stays in the history, but a cow found not sick is not scored as sick.
        assertThat(closed.path("log").findValuesAsText("kind")).contains("REPORT", "NOT_SICK");
        assertThat(casesPoints(a, isolation, cow)).isEqualTo(20);
    }

    int casesPoints(Actor a, UUID barn, String cow) throws Exception {
        for (JsonNode c : call(as(get("/barns/" + barn + "/slots"), a), null, 200).path("cattle"))
            if (c.path("id").asText().equals(cow))
                for (JsonNode f : c.at("/healthIndex/factors"))
                    if (f.path("kind").asText().equals("HEALTH_CASES")) return f.path("points").asInt();
        throw new AssertionError("cow not in barn");
    }

    @Test
    void aCowLeftInIsolationByARecordFromBeforeTheBookAlsoGoesBackToABarnTheOwnerPicks() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID barnB = barn(a, "Chuồng B", "FATTENING"), isolation = barn(a, "Chuồng cách ly", "ISOLATION");
        String cow = cow(a);
        UUID home = barn(a, "Home", "FATTENING");
        UUID lot = existingLot(jdbc, a.farm(), "Source lot", clock.now().toLocalDate().minusDays(40), null, home);
        jdbc.update("update cattle set barn_id=?, production_batch_id=? where id=?::uuid", isolation, lot, cow);
        UUID old = UUID.randomUUID();
        jdbc.update("""
                insert into health_cases(id,farm_id,cattle_id,status,severity,source,opened_at,closed_at,version)
                values (?,?,?::uuid,'CLOSED','MODERATE','LEGACY',?,?,0)
                """, old, a.farm(), cow, clock.now().minusDays(30), clock.now().minusDays(29));

        JsonNode state = call(as(get("/health-cases/states"), mai), null, 200).get(0);
        assertThat(state.path("isolated").asBoolean()).isTrue();
        assertThat(state.path("outcome").isNull()).isTrue();
        assertThat(state.path("homeBarnName").asText()).isEqualTo("Home");
        UUID lotB = existingLot(jdbc, a.farm(), "Lô B", clock.now().toLocalDate().minusDays(5).toString());
        UUID taken = barn(a, "Taken", "FATTENING");
        jdbc.update("update production_batches set barn_id=? where id=?", taken, lotB);
        call(write(post("/health-cases/" + old + "/return"), a), Map.of("toBarnId", taken,
                "at", clock.now().plusMinutes(10).withNano(0).format(LOCAL), "membershipId", mai.member()), 409);
        String task = call(write(post("/health-cases/" + old + "/return"), a), Map.of("toBarnId", barnB,
                "at", clock.now().plusMinutes(10).withNano(0).format(LOCAL), "membershipId", mai.member()), 200)
                .at("/summary/returnTaskId").asText();

        // The vacant barn joins the cow's original lot when the return is accepted.
        call(write(post("/work-tasks/" + task + "/start"), mai), Map.of("expectedVersion",
                call(as(get("/work-tasks/" + task), a), null, 200).path("version").asLong()), 200);
        String code = call(as(get("/cattle/" + cow), a), null, 200).path("code").asText();
        call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 0, "value", List.of(code)))), 200);
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 200);
        // Handed in, the walk-back waits for the owner: the herd record keeps the cow in isolation until accepted.
        assertThat(call(as(get("/cattle/" + cow), a), null, 200).path("barnId").asText()).isEqualTo(isolation.toString());
        assertThat(call(as(get("/work-tasks/pending-moves"), mai), null, 200).findValuesAsText("toBarnId")).containsExactly(barnB.toString());
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        JsonNode moved = call(as(get("/cattle/" + cow), a), null, 200);
        assertThat(moved.path("barnId").asText()).isEqualTo(barnB.toString());
        assertThat(moved.path("productionBatchId").asText()).isEqualTo(lot.toString());
        assertThat(call(as(get("/production-batches/" + lot), a), null, 200).path("barnIds").toString()).contains(barnB.toString());
    }

    @Test
    void aTemperatureCheckIsKeptWithoutOpeningACaseAndAFeverAloneIsReported() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        String cured = cow(a), sick = cow(a), fine = cow(a), hot = cow(a);
        String at = clock.now().minusMinutes(30).format(LOCAL);
        report(mai, cured, clock.now().minusHours(3).format(LOCAL), "MILD", "Ăn chậm");
        JsonNode c = call(as(get("/health-cases"), a), null, 200).get(0);
        decide(a, c.path("id").asText(), Map.of("action", "RECOVERED", "expectedVersion",
                decide(a, c.path("id").asText(), Map.of("action", "WATCH", "expectedVersion", c.path("version").asLong()), 200)
                        .at("/summary/version").asLong()), 200);
        report(mai, sick, clock.now().minusHours(2).format(LOCAL), "MODERATE", "Ho");

        // The field app's check: no sign, no note, a normal temperature.
        for (String cow : List.of(cured, sick, fine))
            call(write(post("/health-records"), mai), check(cow, at, 38.6), 201);
        JsonNode open = call(as(get("/health-cases"), a), null, 200);
        // The recovered cow is not a relapse, the fine one has no case; the sick one's case has the reading.
        assertThat(open).hasSize(1);
        assertThat(open.get(0).path("cattleId").asText()).isEqualTo(sick);
        assertThat(open.get(0).path("reports").asInt()).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from health_records where cattle_id in (?::uuid,?::uuid) and temperature=38.6 and case_id is null",
                Integer.class, cured, fine)).isEqualTo(2);
        // In the cow's log a follow-up reading on its open case is a measurement, never another "Báo bất thường".
        JsonNode sickLog = call(as(get("/cattle/" + sick + "/log"), a), null, 200);
        assertThat(sickLog.findValuesAsText("kind")).containsSubsequence("TEMP", "REPORT");
        assertThat(sickLog.findValuesAsText("title").stream().filter(t -> t.startsWith("Báo bất thường"))).hasSize(1);

        // A fever alone is a report: it opens a case to watch.
        call(write(post("/health-records"), mai), check(hot, at, 39.8), 201);
        JsonNode watched = call(as(get("/health-cases"), a), null, 200);
        assertThat(watched).hasSize(2);
        for (JsonNode w : watched)
            if (w.path("cattleId").asText().equals(hot)) assertThat(w.path("severity").asText()).isEqualTo("MODERATE");
    }

    Map<String, Object> check(String cow, String at, double temperature) {
        return new HashMap<>(Map.of("cattleId", cow, "observedAt", at, "symptoms", "Đo nhiệt", "signs", List.of(),
                "temperature", temperature));
    }

    Map<String, Object> sign(String cow, String at, List<String> signs, Map<String, Object> separation) {
        var body = new HashMap<String, Object>(Map.of("cattleId", cow, "observedAt", at, "symptoms", "Báo từ app",
                "signs", signs, "temperature", 40.2));
        if (separation != null) body.put("separation", separation);
        return body;
    }

    @Test
    void moveAssignmentAndApprovalRevalidateTheWholeGroup() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID home = barn(a, "Home", "FATTENING"), taken = barn(a, "Taken", "FATTENING");
        UUID target = barn(a, "Target", "FATTENING");
        var from = existingLot(jdbc, a.farm(), "Source", clock.now().toLocalDate().minusDays(20), null, home);
        var other = existingLot(jdbc, a.farm(), "Other", clock.now().toLocalDate().minusDays(20), null, taken);
        String one = cow(a), two = cow(a), foreign = cow(a);
        jdbc.update("update cattle set barn_id=?, production_batch_id=? where farm_id=? and id in (?::uuid,?::uuid)",
                home, from, a.farm(), one, two);
        jdbc.update("update cattle set barn_id=?, production_batch_id=? where farm_id=? and id=?::uuid",
                taken, other, a.farm(), foreign);
        String task = taskFor(a, mai, "Move two cows");
        var spec = "/work-tasks/" + task + "/spec";
        var targets = "/work-tasks/" + task + "/targets";
        call(write(put(spec), a), Map.of("taskType", "move", "toBarnId", target), 200);
        call(write(put(targets), a), Map.of("cattleIds", List.of(one, foreign)), 400);
        call(write(put(targets), a), Map.of("cattleIds", List.of(one, two)), 200);
        call(write(put(spec), a), Map.of("taskType", "move", "toBarnId", taken), 409);
        start(mai, a, task);
        var codes = List.of(one, two).stream().map(id -> jdbc.queryForObject(
                "select code from cattle where farm_id=? and id=?::uuid", String.class, a.farm(), id)).toList();
        call(write(post("/work-tasks/" + task + "/evidence"), mai),
                Map.of("items", List.of(Map.of("index", 0, "value", codes))), 200);
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 200);

        jdbc.update("update barns set capacity=1 where farm_id=? and id=?", a.farm(), target);
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 409);
        jdbc.update("update barns set capacity=10 where farm_id=? and id=?", a.farm(), target);
        call(write(put("/production-batches/" + other + "/barns/" + target), a), null, 200);
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 409);
        assertThat(barnOf(a, one)).isEqualTo(home.toString());
        assertThat(barnOf(a, two)).isEqualTo(home.toString());
        assertThat(call(as(get("/work-task-specs?taskIds=" + task), a), null, 200).get(0)
                .at("/review/state").asText()).isEqualTo("SUBMITTED");
    }

    @Test
    void aMoveTaskMovesTheCowOnlyOnceTheOwnerAcceptsAndARefusalLeavesItWhereItWas() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID barnA = barn(a, "Chuồng A", "FATTENING"), barnB = barn(a, "Chuồng B", "FATTENING");
        String cow = cow(a);
        UUID lot = existingLot(jdbc, a.farm(), "Source lot", clock.now().toLocalDate().minusDays(20), null, barnA);
        jdbc.update("update cattle set barn_id=?, production_batch_id=? where id=?::uuid", barnA, lot, cow);
        String task = taskFor(a, mai, "Chuyển sang Chuồng B");
        // Only a move names a target barn; the owner names the cows.
        call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", "other", "toBarnId", barnB), 400);
        JsonNode spec = call(write(put("/work-tasks/" + task + "/spec"), a), Map.of("taskType", "move", "toBarnId", barnB), 200);
        assertThat(spec.path("reviewLevel").asText()).isEqualTo("light");
        assertThat(spec.path("toBarnId").asText()).isEqualTo(barnB.toString());
        call(write(put("/work-tasks/" + task + "/targets"), a), Map.of("cattleIds", List.of(cow)), 200);

        handIn(mai, a, task, cow);
        // Handed in: the worker's app already shows the cow in Chuồng B; the record keeps it in Chuồng A for now.
        JsonNode pending = call(as(get("/work-tasks/pending-moves"), mai), null, 200);
        assertThat(pending).hasSize(1);
        assertThat(pending.get(0).path("cattleId").asText()).isEqualTo(cow);
        assertThat(pending.get(0).path("fromBarnId").asText()).isEqualTo(barnA.toString());
        assertThat(pending.get(0).path("toBarnName").asText()).isEqualTo("Chuồng B");
        assertThat(barnOf(a, cow)).isEqualTo(barnA.toString());

        // Refused: both sides see it where it was.
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "RETURN", "note", "Nhầm con"), 200);
        assertThat(call(as(get("/work-tasks/pending-moves"), a), null, 200)).isEmpty();
        assertThat(barnOf(a, cow)).isEqualTo(barnA.toString());

        // Done again and accepted: it moves, at the time it was handed in.
        String at = call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 200).at("/review/handedInAt").asText();
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        assertThat(barnOf(a, cow)).isEqualTo(barnB.toString());
        assertThat(call(as(get("/work-tasks/pending-moves"), a), null, 200)).isEmpty();
        assertThat(jdbc.queryForObject("select to_char(moved_at,'YYYY-MM-DD\"T\"HH24:MI:SS') from cattle_movement_records where cattle_id=?::uuid and to_barn_id=?",
                String.class, cow, barnB)).isEqualTo(at.substring(0, 19));
    }

    @Test
    void aCulledCowLeavesTheFarmOnlyWhenTheCullingTaskIsAccepted() throws Exception {
        Actor a = owner();
        Actor mai = worker(a);
        UUID barnA = barn(a, "Chuồng A", "FATTENING");
        UUID lot = existingLot(jdbc, a.farm(), "Lô T11", clock.now().toLocalDate().minusDays(20).toString());
        String cow = cow(a);
        jdbc.update("update cattle set barn_id=?, production_batch_id=? where id=?::uuid", barnA, lot, cow);
        report(mai, cow, clock.now().minusHours(3).format(LOCAL), "SEVERE", "Bỏ ăn, nằm liệt");
        JsonNode c = call(as(get("/health-cases"), a), null, 200).get(0);
        String id = c.path("id").asText();
        String at = clock.now().plusMinutes(10).withNano(0).format(LOCAL);
        // Only a case closed as culled is handed out for culling.
        call(write(post("/health-cases/" + id + "/cull"), a), Map.of("at", at, "membershipId", mai.member()), 409);
        long v = decide(a, id, Map.of("action", "TREAT", "expectedVersion", c.path("version").asLong()), 200).at("/summary/version").asLong();
        decide(a, id, Map.of("action", "CULL", "note", "Điều trị 2 đợt không đỡ", "expectedVersion", v), 200);
        // Closed as culled, the cow is still on the farm, waiting for the culling.
        assertThat(call(as(get("/cattle/" + cow), a), null, 200).path("status").asText()).isEqualTo("ACTIVE");

        JsonNode given = call(write(post("/health-cases/" + id + "/cull"), a), Map.of("at", at, "membershipId", mai.member()), 200);
        String task = given.at("/summary/cullTaskId").asText();
        call(write(post("/health-cases/" + id + "/cull"), a), Map.of("at", at, "membershipId", mai.member()), 409);
        JsonNode spec = call(as(get("/work-task-specs?taskIds=" + task), a), null, 200).get(0);
        assertThat(spec.path("taskType").asText()).isEqualTo("cull");
        assertThat(spec.path("reviewLevel").asText()).isEqualTo("strict");
        // The culling belongs to the lot of the case's cow, so Việc hôm nay lists it in that lot's day.
        JsonNode link = call(as(get("/work-task-links?taskIds=" + task), a), null, 200).get(0);
        assertThat(link.path("lotId").asText()).isEqualTo(lot.toString());
        assertThat(link.path("taskType").asText()).isEqualTo("cull");

        start(mai, a, task);
        call(write(post("/work-tasks/" + task + "/evidence"), mai), Map.of("items", List.of(Map.of("index", 0, "value", "Biên bản số 12/TY"))), 200);
        // The photo step counts once its photos are bound (the upload itself is covered by the photo tests).
        jdbc.update("update work_task_specs set submitted = submitted || '[{\"index\":1,\"value\":[\"photo\"]}]'::jsonb where work_task_id=?::uuid", task);
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 200);
        assertThat(call(as(get("/cattle/" + cow), a), null, 200).path("status").asText()).isEqualTo("ACTIVE");

        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "RETURN", "note", "Thiếu chữ ký thú y"), 200);
        assertThat(call(as(get("/cattle/" + cow), a), null, 200).path("status").asText()).isEqualTo("ACTIVE");
        call(write(post("/work-tasks/" + task + "/hand-in"), mai), null, 200);
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 200);

        assertThat(call(as(get("/cattle/" + cow), a), null, 200).path("status").asText()).isEqualTo("EXITED");
        assertThat(jdbc.queryForObject("select exit_type from cattle_exit_records where cattle_id=?::uuid", String.class, cow)).isEqualTo("CULL");
        JsonNode log = call(as(get("/health-cases/" + id), a), null, 200);
        assertThat(log.path("log").findValuesAsText("kind")).contains("CULLED", "CULL", "EXITED");
        assertThat(log.at("/summary/exited").asBoolean()).isTrue();
    }

    String taskFor(Actor a, Actor who, String title) throws Exception {
        String from = clock.now().plusMinutes(5).withNano(0).format(LOCAL), to = clock.now().plusMinutes(35).withNano(0).format(LOCAL);
        return call(write(post("/work-tasks"), a), Map.of("title", title, "scheduledAt", from, "dueAt", to, "priority", "NORMAL",
                "assignedMembershipId", who.member(), "busyUntil", to), 201).path("id").asText();
    }

    void start(Actor who, Actor a, String task) throws Exception {
        call(write(post("/work-tasks/" + task + "/start"), who), Map.of("expectedVersion",
                call(as(get("/work-tasks/" + task), a), null, 200).path("version").asLong()), 200);
    }

    void handIn(Actor who, Actor a, String task, String cow) throws Exception {
        start(who, a, task);
        String code = call(as(get("/cattle/" + cow), a), null, 200).path("code").asText();
        call(write(post("/work-tasks/" + task + "/evidence"), who), Map.of("items", List.of(Map.of("index", 0, "value", List.of(code)))), 200);
        call(write(post("/work-tasks/" + task + "/hand-in"), who), null, 200);
    }

    String barnOf(Actor a, String cow) throws Exception {
        return call(as(get("/cattle/" + cow), a), null, 200).path("barnId").asText();
    }

    UUID barn(Actor a, String name, String purpose) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status,purpose) values (?,?,?,10,'ACTIVE',?)", id, a.farm(), name, purpose);
        return id;
    }

    // ---------------------------------------------------------------- helpers

    /** The lot's primary keeper from yesterday on, written as it stands. */
    void keeps(Actor a, UUID lot, Actor who) {
        jdbc.update("insert into lot_keepers(id,farm_id,production_batch_id,membership_id,role,from_date) values (?,?,?,?,'PRIMARY',?)",
                UUID.randomUUID(), a.farm(), lot, who.member(), clock.now().toLocalDate().minusDays(1));
    }


    String cow(Actor a) throws Exception {
        return call(write(post("/cattle"), a), Map.of("code", "HC" + UUID.randomUUID().toString().substring(0, 6), "breed", "Lai Sind",
                "sex", "MALE", "birthDate", "2024-01-01", "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000,
                "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"), 201).path("id").asText();
    }

    void report(Actor who, String cow, String at, String severity, String symptoms) throws Exception {
        var body = new HashMap<String, Object>(Map.of("cattleId", cow, "observedAt", at, "symptoms", symptoms,
                "severity", severity, "temperature", 39.6));
        call(write(post("/health-records"), who), body, 201);
    }

    JsonNode decide(Actor who, String id, Map<String, Object> body, int code) throws Exception {
        return call(write(post("/health-cases/" + id + "/decision"), who), body, code);
    }

    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    Actor owner() throws Exception {
        String n = "hc_" + UUID.randomUUID().toString().replace("-", "");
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
        return new Actor(b.token(), a.farm(), b.user(), member);
    }

    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder r, Actor a) {
        return r.header("Authorization", "Bearer " + a.token()).header("X-Farm-Id", a.farm())
                .with(http -> { http.setRemoteAddr("health_case_" + a.user()); return http; });
    }

    MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder r, Actor a) {
        return as(r, a).header("Idempotency-Key", UUID.randomUUID());
    }

    JsonNode call(MockHttpServletRequestBuilder r, Object body, int code) throws Exception {
        if (body != null) r.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(r).andExpect(status().is(code)).andReturn().getResponse().getContentAsString()).path("data");
    }
}
