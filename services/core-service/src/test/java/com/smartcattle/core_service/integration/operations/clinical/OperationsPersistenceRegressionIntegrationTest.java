package com.smartcattle.core_service.integration.operations.clinical;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.testsupport.database.DedicatedTestDatabase;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Main runs this only on the dedicated test target; fixtures roll back, with no schema cleanup DDL. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class OperationsPersistenceRegressionIntegrationTest {
    @DynamicPropertySource static void requireTestTarget(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DedicatedTestDatabase::requireConfiguredTarget);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean OperationsClock clock;

    @BeforeEach void businessTime() {
        when(clock.now()).thenReturn(LocalDateTime.of(2026, 10, 23, 12, 0));
    }

    record Actor(UUID farm, UUID user, String token) { }

    @Test void feedDecimalsSurviveReadNameOnlyPatchAndActualExpenseCalculation() throws Exception {
        Actor actor = owner();
        String feed = write(actor, "/feed-types", Map.of("name", "Precise feed", "unit", "bag",
                "kgPerUnit", new BigDecimal("0.10000000000000001"),
                "referencePrice", new BigDecimal("10000000000000000.01")), 201).path("id").asText();
        JsonNode read = call(actor, get("/feed-types/" + feed), null, 200);
        assertThat(read.path("referencePrice").decimalValue()).isEqualByComparingTo("10000000000000000.01");
        assertThat(read.path("kgPerUnit").decimalValue()).isEqualByComparingTo("0.10000000000000001");
        call(actor, patch("/feed-types/" + feed).header("Idempotency-Key", UUID.randomUUID()), Map.of("name", "Renamed feed"), 200);
        assertThat(jdbc.queryForObject("SELECT reference_price FROM feed_types WHERE farm_id=? AND id=?",
                BigDecimal.class, actor.farm(), UUID.fromString(feed))).isEqualByComparingTo("10000000000000000.01");
        assertThat(jdbc.queryForObject("SELECT kg_per_unit FROM feed_types WHERE farm_id=? AND id=?",
                BigDecimal.class, actor.farm(), UUID.fromString(feed))).isEqualByComparingTo("0.10000000000000001");
        String barn = write(actor, "/barns", Map.of("name", "Precision barn", "capacity", 20), 201).path("id").asText();
        String actualId = write(actor, "/daily-feed-logs", Map.of("barnId", barn, "feedTypeId", feed,
                "actualQuantity", new BigDecimal("0.10000000000000001"), "fedAt", "2026-10-20T09:00:00"), 201).path("id").asText();
        JsonNode actual = call(actor, get("/daily-feed-logs/" + actualId), null, 200);
        assertThat(actual.path("unitPrice").decimalValue()).isEqualByComparingTo("10000000000000000.01");
        assertThat(actual.path("quantityKg").decimalValue()).isEqualByComparingTo("0.0100000000000000020000000000000001");
        assertThat(actual.path("costAmount").decimalValue()).isEqualByComparingTo("1000000000000000.1010000000000000001");
        assertThat(expenseAmount(actor, actualId, "FEED")).isEqualByComparingTo("1000000000000000.1010000000000000001");
    }

    @Test void medicationDigitsBoundarySurvivesNameOnlyPatchAndTreatmentCost() throws Exception {
        Actor actor = owner();
        String medication = medication(actor, new BigDecimal("10000000000000000.01"));
        assertThat(call(actor, get("/medications/" + medication), null, 200).path("referencePrice").decimalValue())
                .isEqualByComparingTo("10000000000000000.01");
        call(actor, patch("/medications/" + medication).header("Idempotency-Key", UUID.randomUUID()), Map.of("name", "Renamed medicine"), 200);
        assertThat(jdbc.queryForObject("SELECT reference_price FROM medications WHERE farm_id=? AND id=?",
                BigDecimal.class, actor.farm(), UUID.fromString(medication))).isEqualByComparingTo("10000000000000000.01");
        JsonNode treatment = treatment(actor, medication);
        assertThat(treatment.path("unitPrice").decimalValue()).isEqualByComparingTo("10000000000000000.01");
        assertThat(treatment.path("costAmount").decimalValue()).isEqualByComparingTo("20000000000000000.02");
        assertThat(expenseAmount(actor, treatment.path("id").asText(), "TREATMENT")).isEqualByComparingTo("20000000000000000.02");
    }

    @ParameterizedTest @ValueSource(ints = {1000, 1001, 2000})
    void clinicalVoidPersistsFullReasonWithExpenseHistoryAndSingleReplay(int length) throws Exception {
        Actor actor = owner();
        String id = treatment(actor, medication(actor, BigDecimal.TEN)).path("id").asText();
        UUID record = UUID.fromString(id);
        String route = "/treatment-records/" + id + "/void", key = UUID.randomUUID().toString();
        String reason = "r".repeat(length);
        Map<String, Object> body = Map.of("expectedVersion", 0, "reason", reason);
        JsonNode first = call(actor, post(route).header("Idempotency-Key", key), body, 200);
        assertThat(first.path("recordStatus").asText()).isEqualTo("VOIDED");
        assertThat(first.path("recordVersion").asLong()).isEqualTo(1);
        assertThat(call(actor, post(route).header("Idempotency-Key", key), body, 200)).isEqualTo(first);
        assertThat(call(actor, get("/treatment-records/" + id), null, 200).path("recordStatus").asText()).isEqualTo("VOIDED");
        JsonNode history = call(actor, get("/treatment-records/" + id + "/corrections"), null, 200).path("items");
        assertThat(history).hasSize(1);
        assertThat(history.get(0).path("reason").asText()).isEqualTo(reason);
        assertThat(history.get(0).at("/before/recordStatus").asText()).isEqualTo("ACTIVE");
        assertThat(history.get(0).at("/after/recordStatus").asText()).isEqualTo("VOIDED");
        assertThat(jdbc.queryForObject("SELECT void_reason FROM expense_records WHERE farm_id=? AND source_type='TREATMENT' AND source_id=? AND status='VOID'",
                String.class, actor.farm(), record)).isEqualTo(reason);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM expense_records WHERE farm_id=? AND source_type='TREATMENT' AND source_id=?",
                Long.class, actor.farm(), record)).isEqualTo(1);
        assertThat(receipts(actor, route)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM operations_audit_logs WHERE farm_id=? AND source_type='TREATMENT_RECORD' AND source_id=? AND action='VOID'",
                Long.class, actor.farm(), record)).isEqualTo(1);
    }

    @Test void reason2001RejectsAtomicallyAndDoesNotConsumeIdempotencyKey() throws Exception {
        Actor actor = owner();
        String id = treatment(actor, medication(actor, BigDecimal.TEN)).path("id").asText();
        UUID record = UUID.fromString(id);
        String route = "/treatment-records/" + id + "/void", key = UUID.randomUUID().toString();
        call(actor, post(route).header("Idempotency-Key", key), Map.of("expectedVersion", 0, "reason", "r".repeat(2001)), 400);
        JsonNode current = call(actor, get("/treatment-records/" + id), null, 200);
        assertThat(current.path("recordStatus").asText()).isEqualTo("ACTIVE");
        assertThat(current.path("recordVersion").asLong()).isZero();
        assertThat(call(actor, get("/treatment-records/" + id + "/corrections"), null, 200).path("items")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT status FROM expense_records WHERE farm_id=? AND source_type='TREATMENT' AND source_id=?",
                String.class, actor.farm(), record)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT void_reason FROM expense_records WHERE farm_id=? AND source_type='TREATMENT' AND source_id=?",
                String.class, actor.farm(), record)).isNull();
        assertThat(receipts(actor, route)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM operations_audit_logs WHERE farm_id=? AND source_id=? AND action='VOID'",
                Long.class, actor.farm(), record)).isZero();
        JsonNode accepted = call(actor, post(route).header("Idempotency-Key", key), Map.of("expectedVersion", 0, "reason", "r".repeat(1000)), 200);
        assertThat(accepted.path("recordVersion").asLong()).isEqualTo(1);
        assertThat(receipts(actor, route)).isEqualTo(1);
    }

    private BigDecimal expenseAmount(Actor actor, String id, String source) {
        return jdbc.queryForObject("SELECT amount FROM expense_records WHERE farm_id=? AND source_type=? AND source_id=?",
                BigDecimal.class, actor.farm(), source, UUID.fromString(id));
    }

    private long receipts(Actor actor, String route) {
        return jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts WHERE farm_id=? AND route=?", Long.class, actor.farm(), route);
    }

    private String medication(Actor actor, BigDecimal price) throws Exception {
        return write(actor, "/medications", Map.of("name", "Fixture medicine", "dosageForm", "Liquid", "unit", "ml",
                "basicInstructions", "Fixture only", "withdrawalPeriodDays", 0, "referencePrice", price), 201).path("id").asText();
    }

    private JsonNode treatment(Actor actor, String medication) throws Exception {
        String cattle = write(actor, "/cattle", Map.of("code", "C" + UUID.randomUUID(), "breed", "Brahman", "sex", "MALE",
                "birthDate", "2024-01-01", "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000,
                "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"), 201).path("id").asText();
        return write(actor, "/treatment-records", Map.of("cattleId", cattle, "medicationId", medication, "quantityUsed", 2,
                "conditionDescription", "Observed", "dosage", "Recorded", "startedAt", "2026-10-20T09:00:00"), 201);
    }

    private Actor owner() throws Exception {
        String name = "persistence_" + UUID.randomUUID().toString().replace("-", "");
        String response = mvc.perform(post("/test/farms").with(request -> { request.setRemoteAddr(name); return request; })
                .contentType("application/json").content(json.writeValueAsString(Map.of("username", name,
                        "email", name + "@example.test", "password", "StrongPass!123", "farmName", name))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        JsonNode data = json.readTree(response).path("data");
        return new Actor(UUID.fromString(data.at("/user/memberships/0/farmId").asText()), UUID.fromString(data.at("/user/id").asText()), data.path("token").asText());
    }

    private JsonNode write(Actor actor, String route, Object body, int expected) throws Exception {
        return call(actor, post(route).header("Idempotency-Key", UUID.randomUUID()), body, expected);
    }

    private JsonNode call(Actor actor, MockHttpServletRequestBuilder request, Object body, int expected) throws Exception {
        request.header("Authorization", "Bearer " + actor.token()).header("X-Farm-Id", actor.farm());
        if (body != null) request.contentType("application/json").content(json.writeValueAsString(body));
        String response = mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        // The assertion reader must not reproduce production's double-rounding bug.
        return json.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(response).path("data");
    }
}
