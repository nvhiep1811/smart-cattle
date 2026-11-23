package com.smartcattle.core_service.integration.sales;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.data.redis.database=15")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SaleWithdrawalSafetyIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();

    @DynamicPropertySource
    static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }

    @AfterAll
    static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired JdbcTemplate jdbc;

    record Actor(String token, UUID farm, UUID user, UUID member) { }

    private Actor owner() throws Exception {
        String n = "wdr_" + UUID.randomUUID().toString().replace("-", "");
        var data = call(post("/test/farms").with(r -> { r.setRemoteAddr(n); return r; }),
                Map.of("username", n, "email", n + "@example.test", "password", "StrongPass!123", "farmName", n), 201);
        return new Actor(data.path("token").asString(),
                UUID.fromString(data.at("/user/memberships/0/farmId").asString()),
                UUID.fromString(data.at("/user/id").asString()),
                UUID.fromString(data.at("/user/memberships/0/id").asString()));
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder r, Actor a) {
        return r.header("Authorization", "Bearer " + a.token()).header("X-Farm-Id", a.farm());
    }

    private JsonNode call(MockHttpServletRequestBuilder r, Object body, int expected) throws Exception {
        if (body != null) r.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(r).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString()).path("data");
    }

    private JsonNode write(Actor a, String path, Object body, int expected) throws Exception {
        return call(as(post(path), a).header("Idempotency-Key", UUID.randomUUID()), body, expected);
    }

    private JsonNode read(Actor a, String path, int expected) throws Exception {
        return call(as(get(path), a), null, expected);
    }

    private String cattle(Actor a) throws Exception {
        return write(a, "/cattle", Map.of(
                "code", "W" + UUID.randomUUID().toString().substring(0, 8),
                "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01",
                "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000,
                "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"), 201).path("id").asString();
    }

    private String medication(Actor a, int withdrawalDays) throws Exception {
        return write(a, "/medications", Map.of(
                "name", "Med-" + withdrawalDays + "-" + UUID.randomUUID().toString().substring(0, 6),
                "dosageForm", "Injection", "unit", "ml", "basicInstructions", "IM injection",
                "withdrawalPeriodDays", withdrawalDays, "referencePrice", 10000), 201).path("id").asString();
    }

    private String treatment(Actor a, String cattleId, String medId, String startedAt, String endedAt) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("cattleId", cattleId);
        body.put("medicationId", medId);
        body.put("conditionDescription", "Fever");
        body.put("dosage", "5ml");
        body.put("startedAt", startedAt);
        body.put("quantityUsed", 5);
        if (endedAt != null) {
            body.put("endedAt", endedAt);
            body.put("result", "Recovered");
        }
        return write(a, "/treatment-records", body, 201).path("id").asString();
    }

    /** A drug given by handed-in lot work (a deworming), written as the hand-in would. */
    private void dose(Actor a, String cattleId, String medId, Integer days, String givenAt) {
        UUID task = UUID.randomUUID();
        // work_tasks: NOT NULL id, farm_id, scheduled_at, assigned_membership_id, status, created_by (V4); a source-less
        // task needs title, due_at, priority (V59 ck_work_source); COMPLETED needs progress_percent 100 (ck_work_progress).
        jdbc.update("insert into work_tasks(id,farm_id,title,status,priority,progress_percent,created_by,assigned_membership_id,"
                + "scheduled_at,due_at) values (?,?,'Tẩy giun','COMPLETED','NORMAL',100,?,?,?::timestamp,?::timestamp)",
                task, a.farm(), a.user(), a.member(), givenAt, givenAt);
        jdbc.update("insert into medication_doses(id,farm_id,cattle_id,work_task_id,source,medication_id,medication_name,"
                + "withdrawal_period_days,given_at,created_by) values (?,?,?,?,'DEWORM',?::uuid,'Ivermectin 1%',?,?::timestamp,?)",
                UUID.randomUUID(), a.farm(), UUID.fromString(cattleId), task, medId, days, givenAt, a.user());
    }

    private Map<String, Object> saleDraft(String cattleId, String soldAt, String salePlanItemId) {
        Map<String, Object> line = new HashMap<>(Map.of(
                "cattleId", cattleId, "actualWeightKg", 300, "pricePerKg", 85000));
        if (salePlanItemId != null) line.put("salePlanItemId", salePlanItemId);
        return Map.of("soldAt", soldAt, "items", List.of(line));
    }

    @Test
    void aLotDewormingBlocksTheSaleUntilItsWithdrawalEndsAndAnUnknownOneBlocksForGood() throws Exception {
        Actor a = owner();
        String med = medication(a, 28);

        // Given 2026-08-01 08:00 with 28 days: blocked until 2026-08-29 08:00, sold from then on.
        String cow = cattle(a);
        dose(a, cow, med, 28, "2026-08-01T08:00:00");
        write(a, "/sale-transactions/preview", saleDraft(cow, "2026-08-29T07:59:59", null), 409);
        var clear = write(a, "/sale-transactions/preview", saleDraft(cow, "2026-08-29T08:00:00", null), 201);
        write(a, "/sale-transactions/confirm", Map.of("previewId", clear.path("id").asString()), 201);

        // A deworming and a later treatment: the later clearing wins.
        String both = cattle(a);
        dose(a, both, med, 28, "2026-08-01T08:00:00");
        String med3 = medication(a, 3);
        treatment(a, both, med3, "2026-08-27T08:00:00", "2026-08-28T10:00:00"); // clears 2026-08-31T10:00
        write(a, "/sale-transactions/preview", saleDraft(both, "2026-08-31T09:59:59", null), 409);
        write(a, "/sale-transactions/preview", saleDraft(both, "2026-08-31T10:00:00", null), 201);

        // No drug named on the work: unknown withdrawal, never sold on a guess.
        String unknown = cattle(a);
        dose(a, unknown, null, null, "2026-06-01T08:00:00");
        write(a, "/sale-transactions/preview", saleDraft(unknown, "2026-09-01T10:00:00", null), 409);
    }

    @Test
    void ongoingUnknownZeroDayPositiveOverlappingAndVoidedWithdrawalsAreEnforced() throws Exception {
        Actor a = owner();

        // 1. Ongoing (uncompleted) treatment blocks sale preview even for a 0-day med.
        String ongoingCattle = cattle(a);
        String zeroMed = medication(a, 0);
        treatment(a, ongoingCattle, zeroMed, "2026-08-10T08:00:00", null);
        write(a, "/sale-transactions/preview", saleDraft(ongoingCattle, "2026-09-01T10:00:00", null), 409);

        // 2. Zero-day withdrawal clears immediately at endedAt.
        String zeroCattle = cattle(a);
        treatment(a, zeroCattle, zeroMed, "2026-08-10T08:00:00", "2026-08-15T10:00:00");
        write(a, "/sale-transactions/preview", saleDraft(zeroCattle, "2026-08-15T09:59:59", null), 409);
        var zeroPreview = write(a, "/sale-transactions/preview", saleDraft(zeroCattle, "2026-08-15T10:00:00", null), 201);
        write(a, "/sale-transactions/confirm", Map.of("previewId", zeroPreview.path("id").asString()), 201);

        // 3. Unknown (NULL) withdrawal period never silently passes.
        String unknownCattle = cattle(a);
        String unknownTx = treatment(a, unknownCattle, zeroMed, "2026-08-01T08:00:00", "2026-08-05T10:00:00");
        jdbc.update("UPDATE treatment_records SET withdrawal_period_days = NULL WHERE id = ?", UUID.fromString(unknownTx));
        write(a, "/sale-transactions/preview", saleDraft(unknownCattle, "2026-09-01T10:00:00", null), 409);

        // 4. Positive + overlapping treatments use max(endedAt + withdrawalDays), voided treatments ignored.
        String overlapCattle = cattle(a);
        String med3 = medication(a, 3);
        String med10 = medication(a, 10);
        String med30Void = medication(a, 30);
        treatment(a, overlapCattle, med3, "2026-08-01T08:00:00", "2026-08-02T10:00:00"); // clears 2026-08-05T10:00:00
        treatment(a, overlapCattle, med10, "2026-08-01T08:00:00", "2026-08-04T12:00:00"); // clears 2026-08-14T12:00:00
        String voidedTx = treatment(a, overlapCattle, med30Void, "2026-08-01T08:00:00", "2026-08-04T12:00:00");
        write(a, "/treatment-records/" + voidedTx + "/void", Map.of("expectedVersion", 0, "reason", "Wrong entry"), 200);

        write(a, "/sale-transactions/preview", saleDraft(overlapCattle, "2026-08-14T11:59:59", null), 409);
        var clearPreview = write(a, "/sale-transactions/preview", saleDraft(overlapCattle, "2026-08-14T12:00:00", null), 201);
        write(a, "/sale-transactions/confirm", Map.of("previewId", clearPreview.path("id").asString()), 201);
    }

    @Test
    void stalePreviewIsBlockedAtLockedConfirmOnBothDirectAndPlanLinkedPaths() throws Exception {
        Actor a = owner();
        String directCattle = cattle(a);
        String planCattle = cattle(a);
        String med7 = medication(a, 7);

        var plan = write(a, "/sale-plans", Map.of(
                "name", "Clean plan", "expectedSaleDate", "2026-09-10",
                "items", List.of(Map.of("cattleId", planCattle, "preparationStatus", "READY",
                        "expectedWeightKg", 300, "expectedPricePerKg", 80000))), 201);
        String itemId = plan.at("/items/0/id").asString();

        var directPreview = write(a, "/sale-transactions/preview", saleDraft(directCattle, "2026-09-10T09:00:00", null), 201);
        var planPreview = write(a, "/sale-transactions/preview", saleDraft(planCattle, "2026-09-10T09:00:00", itemId), 201);

        // New treatment recorded AFTER clean preview makes both previews unsafe at confirm time.
        treatment(a, directCattle, med7, "2026-09-04T08:00:00", "2026-09-05T08:00:00");
        treatment(a, planCattle, med7, "2026-09-04T08:00:00", "2026-09-05T08:00:00");

        write(a, "/sale-transactions/confirm", Map.of("previewId", directPreview.path("id").asString()), 409);
        write(a, "/sale-transactions/confirm", Map.of("previewId", planPreview.path("id").asString()), 409);
        assertThat(jdbc.queryForObject("select count(*) from sale_transactions where farm_id = ?", Integer.class, a.farm())).isZero();
        assertThat(jdbc.queryForObject("select status from cattle where id = ?", String.class, UUID.fromString(directCattle))).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("select status from cattle where id = ?", String.class, UUID.fromString(planCattle))).isEqualTo("ACTIVE");
    }

    @Test
    void salePlanSurfacesReasonsAndBlocksReadyAndMortalityExitRemainsAllowedAndPostSaleClinicalEditsBlocked() throws Exception {
        Actor a = owner();
        String c = cattle(a);
        String med14 = medication(a, 14);
        treatment(a, c, med14, "2026-08-20T08:00:00", "2026-08-22T08:00:00"); // clears 2026-09-05

        // Cannot mark READY while expectedSaleDate is inside withdrawal.
        write(a, "/sale-plans", Map.of(
                "name", "Too early", "expectedSaleDate", "2026-09-01",
                "items", List.of(Map.of("cattleId", c, "preparationStatus", "READY",
                        "expectedWeightKg", 300, "expectedPricePerKg", 80000))), 409);

        // PLANNED is accepted, but load() surfaces WITHDRAWAL_PERIOD_ACTIVE and keeps totalExpectedRevenue null.
        var planned = write(a, "/sale-plans", Map.of(
                "name", "Planned", "expectedSaleDate", "2026-09-01",
                "items", List.of(Map.of("cattleId", c, "preparationStatus", "PLANNED",
                        "expectedWeightKg", 300, "expectedPricePerKg", 80000))), 201);
        assertThat(planned.at("/estimate/totalExpectedRevenue").isNull()).isTrue();
        assertThat(planned.at("/estimate/reasons").toString()).contains("WITHDRAWAL_PERIOD_ACTIVE");

        // Mortality/exit is NEVER blocked by withdrawal!
        write(a, "/cattle-exits", Map.of("cattleId", c, "exitType", "DEATH",
                "exitedAt", "2026-08-25T09:00:00", "reason", "Died during withdrawal"), 201);

        // Sold cattle cannot have prior treatments corrected or voided.
        String soldCattle = cattle(a);
        String med1 = medication(a, 1);
        String txId = treatment(a, soldCattle, med1, "2026-08-01T08:00:00", "2026-08-02T08:00:00");
        var salePreview = write(a, "/sale-transactions/preview", saleDraft(soldCattle, "2026-09-01T08:00:00", null), 201);
        write(a, "/sale-transactions/confirm", Map.of("previewId", salePreview.path("id").asString()), 201);

        write(a, "/treatment-records/" + txId + "/corrections", Map.of(
                "expectedVersion", 0, "reason", "Post-sale edit attempt",
                "values", Map.of("conditionDescription", "Edited", "dosage", "10ml")), 409);
        write(a, "/treatment-records/" + txId + "/void", Map.of(
                "expectedVersion", 0, "reason", "Post-sale void attempt"), 409);
        assertThat(read(a, "/treatment-records/" + txId, 200).path("recordStatus").asString()).isEqualTo("ACTIVE");
    }
}
