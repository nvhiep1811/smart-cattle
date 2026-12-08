package com.smartcattle.core_service.integration.operations.intake;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(properties = "app.subscription.entitlements.mode=ENFORCE")
@AutoConfigureMockMvc
class SelfIntakeIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired OperationsClock clock;
    record Actor(String token, UUID farm, UUID user, UUID member, String username) { }

    @BeforeEach
    void configureDefaultPlan() {
        UUID defaultPlan = jdbc.queryForObject("SELECT id FROM service_plans WHERE is_default=true", UUID.class);
        EntitlementTestFixtures.configure(jdbc, defaultPlan);
    }

    @Test
    void theOwnerEntersCowsAndTheyJoinANewLotAtOnce() throws Exception {
        Actor a = owner();
        UUID barn = addBarn(a, "Chuồng A", 10, null);
        addStockTag(a, "VN-0101");
        addStockTag(a, "VN-0102");

        Map<String, Object> body = baseRequest(barn, List.of(
                cow("STOCK", "VN-0101", 412, 38.6, true, null, null, null),
                cow("STOCK", "VN-0102", 398, 38.5, true, null, null, null),
                cow("ON_COW", "MUA-09", 405, null, null, null, null, null)));

        JsonNode data = call(write(post("/intake-orders/self"), a), body, 201);
        String expectedDay = clock.now().toLocalDate().format(DateTimeFormatter.ofPattern("dd/MM"));
        assertThat(data.path("lotName").asText()).isEqualTo("Brahman lai · " + expectedDay);
        assertThat(data.path("cows").asInt()).isEqualTo(3);
        assertThat(data.path("withoutTemperature").asInt()).isEqualTo(1);
        assertThat(data.path("withoutCondition").asInt()).isEqualTo(1);

        UUID orderId = UUID.fromString(data.path("orderId").asText());
        UUID lotId = UUID.fromString(data.path("lotId").asText());
        assertThat(jdbc.queryForObject(
                "select count(*) from cattle where farm_id=? and barn_id=? and production_batch_id=? and status='ACTIVE'",
                Integer.class, a.farm(), barn, lotId)).isEqualTo(3);
        assertThat(jdbc.queryForObject(
                "select name from production_batches where farm_id=? and id=?",
                String.class, a.farm(), lotId)).isEqualTo("Brahman lai · " + expectedDay);
        Map<String, Object> orderRow = jdbc.queryForMap(
                "select self_entered, work_task_id from intake_orders where farm_id=? and id=?", a.farm(), orderId);
        assertThat(orderRow.get("self_entered")).isEqualTo(true);
        assertThat(orderRow.get("work_task_id")).isNull();
        assertThat(jdbc.queryForObject(
                "select count(*) from intake_order_lines where farm_id=? and order_id=? and cattle_id is not null",
                Integer.class, a.farm(), orderId)).isEqualTo(3);
        // Stock tags are now worn by active cattle, so no longer FREE.
        JsonNode freeTags = call(as(get("/ear-tags?status=FREE"), a), null, 200).path("tags");
        assertThat(freeTags.toString()).doesNotContain("VN-0101").doesNotContain("VN-0102");
    }

    @Test
    void ownTagsAreTrimmedAndUppercased() throws Exception {
        Actor a = owner();
        UUID barn = addBarn(a, "Chuồng A", 10, null);
        Map<String, Object> body = baseRequest(barn, List.of(
                cow("ON_COW", " vn-0101 ", 400, null, null, null, null, null)));

        call(write(post("/intake-orders/self"), a), body, 201);
        String code = jdbc.queryForObject("select code from cattle where farm_id=?", String.class, a.farm());
        assertThat(code).isEqualTo("VN-0101");
    }

    @Test
    void aRepeatedTagIsReportedOnTheLaterRow() throws Exception {
        Actor a = owner();
        UUID barn = addBarn(a, "Chuồng A", 10, null);
        Map<String, Object> body = baseRequest(barn, List.of(
                cow("ON_COW", " vn-0101 ", 400, null, null, null, null, null),
                cow("ON_COW", "VN-0102", 410, null, null, null, null, null),
                cow("ON_COW", "VN-0101", 420, null, null, null, null, null)));

        JsonNode root = callRaw(write(post("/intake-orders/self"), a), body, 400);
        assertThat(root.path("message").asText()).startsWith("cows[2].earTagCode:");
        assertThat(cattleCount(a)).isZero();
    }

    @Test
    void wellWithFeverIsRefusedOnThatRow() throws Exception {
        Actor a = owner();
        UUID barn = addBarn(a, "Chuồng A", 10, null);
        Map<String, Object> body = baseRequest(barn, List.of(
                cow("ON_COW", "VN-0101", 400, 38.5, true, null, null, null),
                cow("ON_COW", "VN-0102", 410, 39.5, true, null, null, null)));

        JsonNode root = callRaw(write(post("/intake-orders/self"), a), body, 400);
        assertThat(root.path("message").asText()).startsWith("cows[1].healthy:");
        assertThat(cattleCount(a)).isZero();
    }

    @Test
    void feverAloneRecordsTheCowAsNotWell() throws Exception {
        Actor a = owner();
        UUID barn = addBarn(a, "Chuồng A", 10, null);
        Map<String, Object> body = baseRequest(barn, List.of(
                cow("ON_COW", "FEV-01", 400, 39.8, null, null, null, null)));

        JsonNode data = call(write(post("/intake-orders/self"), a), body, 201);
        UUID orderId = UUID.fromString(data.path("orderId").asText());
        Map<String, Object> line = jdbc.queryForMap(
                "select healthy, signals::text as signals, cattle_id from intake_order_lines where farm_id=? and order_id=?",
                a.farm(), orderId);
        assertThat(line.get("healthy")).isEqualTo(false);
        assertThat((String) line.get("signals")).contains("FEVER");
        UUID cowId = (UUID) line.get("cattle_id");
        assertThat(jdbc.queryForObject(
                "select initial_health_status from cattle_intake_records where farm_id=? and cattle_id=?",
                String.class, a.farm(), cowId)).isEqualTo("Có triệu chứng");
        assertThat(jdbc.queryForObject(
                "select symptoms from health_records where farm_id=? and cattle_id=?",
                String.class, a.farm(), cowId)).contains("Khám lúc nhập: sốt");
    }

    @Test
    void nothingMeasuredMakesNoHealthRecord() throws Exception {
        Actor a = owner();
        UUID barn = addBarn(a, "Chuồng A", 10, null);
        Map<String, Object> body = baseRequest(barn, List.of(
                cow("ON_COW", "NOM-01", 390, null, null, null, null, null)));

        JsonNode data = call(write(post("/intake-orders/self"), a), body, 201);
        assertThat(data.path("withoutTemperature").asInt()).isEqualTo(1);
        assertThat(data.path("withoutCondition").asInt()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from health_records where farm_id=?", Integer.class, a.farm()))
                .isZero();
    }

    @Test
    void aShortBarnTakesTheNewBarnInTheSameStep() throws Exception {
        Actor a = owner();
        UUID barnA = addBarn(a, "Chuồng A", 2, null);
        Map<String, Object> body = baseRequest(barnA, List.of(
                cow("ON_COW", "NB-01", 390, null, null, null, null, null),
                cow("ON_COW", "NB-02", 400, null, null, null, null, null),
                cow("ON_COW", "NB-03", 410, null, null, null, null, null)));
        body.put("newBarn", Map.of("name", "Chuồng E", "capacity", 1));

        JsonNode data = call(write(post("/intake-orders/self"), a), body, 201);
        UUID lotId = UUID.fromString(data.path("lotId").asText());
        assertThat(jdbc.queryForObject(
                "select count(*) from lot_barns where farm_id=? and production_batch_id=?",
                Integer.class, a.farm(), lotId)).isEqualTo(2);
        UUID barnE = jdbc.queryForObject(
                "select id from barns where farm_id=? and name='Chuồng E' and status='ACTIVE'",
                UUID.class, a.farm());
        assertThat(jdbc.queryForObject(
                "select barn_id from cattle where farm_id=? and code='NB-03'",
                UUID.class, a.farm())).isEqualTo(barnE);
    }

    @Test
    void aBarnTakenMeanwhileRefusesEverything() throws Exception {
        Actor a = owner();
        UUID barnA = addBarn(a, "Chuồng A", 2, null);
        UUID existingLot = UUID.randomUUID();
        jdbc.update("insert into production_batches(id,farm_id,name,start_date,status) values (?,?,'Lô cũ',current_date,'ACTIVE')",
                existingLot, a.farm());
        jdbc.update("insert into lot_barns(farm_id,production_batch_id,barn_id) values (?,?,?)",
                a.farm(), existingLot, barnA);

        Map<String, Object> body = baseRequest(barnA, List.of(
                cow("ON_COW", "TK-01", 390, null, null, null, null, null),
                cow("ON_COW", "TK-02", 400, null, null, null, null, null),
                cow("ON_COW", "TK-03", 410, null, null, null, null, null)));
        body.put("newBarn", Map.of("name", "Chuồng E", "capacity", 1));

        JsonNode root = callRaw(write(post("/intake-orders/self"), a), body, 409);
        assertThat(root.path("message").asText()).startsWith("barnId:");
        assertThat(cattleCount(a)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from intake_orders where farm_id=?", Integer.class, a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from barns where farm_id=? and name='Chuồng E'", Integer.class, a.farm())).isZero();
    }

    @Test
    void overTheCattleLimitLeavesNothingBehind() throws Exception {
        Actor a = owner();
        policy(a, 1L);
        UUID barnA = addBarn(a, "Chuồng A", 1, null);
        Map<String, Object> body = baseRequest(barnA, List.of(
                cow("ON_COW", "LIM-01", 390, null, null, null, null, null),
                cow("ON_COW", "LIM-02", 400, null, null, null, null, null)));
        body.put("newBarn", Map.of("name", "Chuồng E", "capacity", 1));

        mvc.perform(write(post("/intake-orders/self"), a)
                        .contentType("application/json")
                        .content(json.writeValueAsString(body)))
                .andExpect(status().is(409));

        assertThat(cattleCount(a)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from production_batches where farm_id=?", Integer.class, a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from intake_orders where farm_id=?", Integer.class, a.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from barns where farm_id=? and name='Chuồng E'", Integer.class, a.farm())).isZero();
    }

    @Test
    void keepersMustBeFreeFieldWorkers() throws Exception {
        Actor a = owner();
        Actor busyWorker = worker(a);
        Actor freeWorker = worker(a);
        UUID barn1 = addBarn(a, "Chuồng 1", 10, null);
        UUID barn2 = addBarn(a, "Chuồng 2", 10, null);

        // First intake assigns busyWorker to lot 1.
        Map<String, Object> first = baseRequest(barn1, List.of(
                cow("ON_COW", "KP-01", 400, null, null, null, null, null)));
        first.put("keeperMembershipIds", List.of(busyWorker.member()));
        UUID lot1 = UUID.fromString(call(write(post("/intake-orders/self"), a), first, 201).path("lotId").asText());
        assertThat(jdbc.queryForObject(
                "select count(*) from lot_keepers where farm_id=? and production_batch_id=? and membership_id=?",
                Integer.class, a.farm(), lot1, busyWorker.member())).isEqualTo(1);

        // Trying to assign busyWorker to lot 2 fails with 400 keeperMembershipIds:
        Map<String, Object> bad = baseRequest(barn2, List.of(
                cow("ON_COW", "KP-02", 400, null, null, null, null, null)));
        bad.put("keeperMembershipIds", List.of(busyWorker.member()));
        JsonNode err = callRaw(write(post("/intake-orders/self"), a), bad, 400);
        assertThat(err.path("message").asText()).startsWith("keeperMembershipIds:");

        // Free worker succeeds (different breed so lot name on the same day stays unique).
        Map<String, Object> ok = baseRequest(barn2, List.of(
                cow("ON_COW", "KP-02", 400, null, null, null, null, null)));
        ok.put("breed", "Charolais");
        ok.put("keeperMembershipIds", List.of(freeWorker.member()));
        UUID lot2 = UUID.fromString(call(write(post("/intake-orders/self"), a), ok, 201).path("lotId").asText());
        assertThat(jdbc.queryForObject(
                "select count(*) from lot_keepers where farm_id=? and production_batch_id=? and membership_id=?",
                Integer.class, a.farm(), lot2, freeWorker.member())).isEqualTo(1);
    }

    @Test
    void onlyASickCowGoesIntoIsolation() throws Exception {
        Actor a = owner();
        UUID barnA = addBarn(a, "Chuồng A", 10, null);
        UUID iso = addBarn(a, "Cách ly", 5, "ISOLATION");

        // Healthy cow into isolation -> 400 cows[0].isolationBarnId:
        Map<String, Object> bad = baseRequest(barnA, List.of(
                cow("ON_COW", "ISO-01", 400, 38.5, true, null, null, iso)));
        JsonNode err = callRaw(write(post("/intake-orders/self"), a), bad, 400);
        assertThat(err.path("message").asText()).startsWith("cows[0].isolationBarnId:");

        // Cow with contagious sign goes into isolation and stays in the new lot.
        Map<String, Object> ok = baseRequest(barnA, List.of(
                cow("ON_COW", "ISO-01", 400, 38.8, null, List.of("SKIN_NODULES"), null, iso),
                cow("ON_COW", "ISO-02", 410, 38.5, true, null, null, null)));
        UUID lotId = UUID.fromString(call(write(post("/intake-orders/self"), a), ok, 201).path("lotId").asText());
        Map<String, Object> sick = jdbc.queryForMap(
                "select barn_id, production_batch_id from cattle where farm_id=? and code='ISO-01'", a.farm());
        assertThat(sick.get("barn_id")).isEqualTo(iso);
        assertThat(sick.get("production_batch_id")).isEqualTo(lotId);
        // Isolation barn is not attached to lot_barns.
        assertThat(jdbc.queryForObject(
                "select count(*) from lot_barns where farm_id=? and production_batch_id=? and barn_id=?",
                Integer.class, a.farm(), lotId, iso)).isZero();
    }

    @Test
    void theSameKeyEntersOnce() throws Exception {
        Actor a = owner();
        UUID barn = addBarn(a, "Chuồng A", 10, null);
        Map<String, Object> body = baseRequest(barn, List.of(
                cow("ON_COW", "IDEM-01", 400, null, null, null, null, null)));
        String key = UUID.randomUUID().toString();

        String firstOrder = call(as(post("/intake-orders/self"), a).header("Idempotency-Key", key), body, 201)
                .path("orderId").asText();
        String secondOrder = call(as(post("/intake-orders/self"), a).header("Idempotency-Key", key), body, 201)
                .path("orderId").asText();
        assertThat(secondOrder).isEqualTo(firstOrder);
        assertThat(cattleCount(a)).isEqualTo(1);
    }

    @Test
    void workersCannotEnterCows() throws Exception {
        Actor a = owner();
        Actor w = worker(a);
        UUID barn = addBarn(a, "Chuồng A", 10, null);
        Map<String, Object> body = baseRequest(barn, List.of(
                cow("ON_COW", "WK-01", 400, null, null, null, null, null)));

        callRaw(write(post("/intake-orders/self"), w), body, 403);
    }

    @Test
    void theIntakeRecordReadsBackForTheCow() throws Exception {
        Actor a = owner();
        UUID barn = addBarn(a, "Chuồng A", 10, null);
        Map<String, Object> body = baseRequest(barn, List.of(
                cow("ON_COW", "RD-01", 412.5, 38.6, true, null, null, null)));

        call(write(post("/intake-orders/self"), a), body, 201);
        UUID cowId = jdbc.queryForObject("select id from cattle where farm_id=? and code='RD-01'", UUID.class, a.farm());

        JsonNode rec = call(as(get("/cattle/" + cowId + "/intake-record"), a), null, 200);
        assertThat(rec.path("weightKg").decimalValue()).isEqualByComparingTo("412.5");
        assertThat(rec.path("workTaskId").isNull()).isTrue();
        assertThat(rec.path("recordedByName").asText()).isNotBlank();
    }

    private UUID addBarn(Actor a, String name, int capacity, String purpose) {
        UUID id = UUID.randomUUID();
        if (purpose == null) {
            jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,?,?,'ACTIVE')",
                    id, a.farm(), name, capacity);
        } else {
            jdbc.update("insert into barns(id,farm_id,name,capacity,status,purpose) values (?,?,?,?,'ACTIVE',?)",
                    id, a.farm(), name, capacity, purpose);
        }
        return id;
    }

    private void addStockTag(Actor a, String code) {
        jdbc.update("insert into ear_tags(id,farm_id,code,created_by) values (?,?,?,?)",
                UUID.randomUUID(), a.farm(), code, a.user());
    }

    private int cattleCount(Actor a) {
        Integer n = jdbc.queryForObject("select count(*) from cattle where farm_id=?", Integer.class, a.farm());
        return n == null ? 0 : n;
    }

    private Map<String, Object> baseRequest(UUID barnId, List<Map<String, Object>> cows) {
        Map<String, Object> m = new HashMap<>();
        m.put("breed", "Brahman lai");
        m.put("ageMonths", 18);
        m.put("sex", "MALE");
        m.put("pricePerHead", 10800000);
        m.put("source", "Trại Ba Vì");
        m.put("barnId", barnId);
        m.put("cows", cows);
        return m;
    }

    private Map<String, Object> cow(String tagSource, String code, Number weight, Number temp, Boolean healthy,
            List<String> signs, List<String> otherSigns, UUID isolationBarnId) {
        Map<String, Object> m = new HashMap<>();
        m.put("tagSource", tagSource);
        m.put("earTagCode", code);
        m.put("weightKg", weight);
        if (temp != null) m.put("temperature", temp);
        if (healthy != null) m.put("healthy", healthy);
        if (signs != null) m.put("signs", signs);
        if (otherSigns != null) m.put("otherSigns", otherSigns);
        if (isolationBarnId != null) m.put("isolationBarnId", isolationBarnId);
        return m;
    }

    private void policy(Actor a, Long quota) {
        EntitlementTestFixtures.setFreeAccountPolicy(jdbc, a.user(), """
                {"schemaVersion":2,"capabilities":[],
                 "limits":{"activeCattle":%s,"workerSeats":10,"aiAgentMonthly":0,"aiVisionMonthly":0}}
                """.formatted(quota));
    }

    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    Actor owner() throws Exception {
        String n = "self_" + UUID.randomUUID().toString().replace("-", "");
        var d = call(post("/test/farms").with(r -> { r.setRemoteAddr(n); return r; }),
                Map.of("username", n, "email", n + "@example.test", "password", "StrongPass!123", "farmName", n), 201);
        Actor a = new Actor(d.path("token").asText(), UUID.fromString(d.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(d.at("/user/id").asText()), UUID.fromString(d.at("/user/memberships/0/id").asText()), n);
        return a;
    }

    Actor worker(Actor a) throws Exception {
        Actor b = owner();
        UUID member = UUID.randomUUID();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",
                member, a.farm(), b.user());
        return new Actor(b.token(), a.farm(), b.user(), member, b.username());
    }

    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder r, Actor a) {
        return r.header("Authorization", "Bearer " + a.token()).header("X-Farm-Id", a.farm())
                .with(http -> { http.setRemoteAddr("self_" + a.user()); return http; });
    }

    MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder r, Actor a) {
        return as(r, a).header("Idempotency-Key", UUID.randomUUID());
    }

    JsonNode call(MockHttpServletRequestBuilder r, Object body, int code) throws Exception {
        return callRaw(r, body, code).path("data");
    }

    JsonNode callRaw(MockHttpServletRequestBuilder r, Object body, int code) throws Exception {
        if (body != null) r.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(r).andExpect(status().is(code)).andReturn().getResponse().getContentAsString());
    }
}
