package com.smartcattle.core_service.integration.operations;

import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Regression coverage for stock replacement deltas, withdrawal-safe voids, linked physical returns, and direct stock item routes. */
@Import(StockLedgerHardeningIntegrationTest.BusinessTime.class)
class StockLedgerHardeningIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();

    @TestConfiguration
    static class BusinessTime {
        @Bean
        @Primary
        OperationsClock stockHardeningClock() {
            return new OperationsClock(Clock.fixed(
                    Instant.parse("2026-09-09T15:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh")));
        }
    }

    @DynamicPropertySource
    static void schema(DynamicPropertyRegistry registry) {
        SCHEMA.bind(registry);
    }

    @AfterAll
    static void cleanup(@Autowired JdbcTemplate jdbc) {
        SCHEMA.drop(jdbc);
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    JdbcTemplate jdbc;

    private record TestActor(UUID farm, UUID user, String token) { }

    @Test
    void replacementDebitsOnlyPositiveExcessAndRespectsLinkedReturnsAndPreCutoverCutoffs() throws Exception {
        TestActor owner = createOwner();
        String barn = write(owner, "/barns", Map.of("name", "Barn-R", "capacity", 20), 201).path("id").asText();
        String batch = write(owner, "/production-batches", Map.of("name", "Batch-R", "startDate", "2026-01-01"), 201)
                .path("id").asText();
        cattle(owner, barn, batch);

        String trackedFeed = write(owner, "/feed-types",
                Map.of("name", "Tracked Corn", "unit", "kg", "referencePrice", 5), 201).path("id").asText();
        JsonNode activated = write(owner, "/stock-items/activate", Map.of(
                "itemKind", "FEED", "itemId", trackedFeed, "openingBalance", 50,
                "lowStockThreshold", 5, "reason", "Initial stock"), 201);
        String feedStockId = activated.path("id").asText();

        // F9.2: Direct notification deep-link routes by stockItemId succeed.
        assertThat(read(owner, "/stock-items/" + feedStockId).path("itemId").asText()).isEqualTo(trackedFeed);
        assertThat(read(owner, "/stock-items/" + feedStockId + "/ledger").path("items")).hasSize(1);

        // Replacement chain 1: log 10 -> void -> replace with 9 does NOT double-debit stock (stays 40).
        String sched1 = write(owner, "/feeding-schedules", Map.of(
                "productionBatchId", batch, "feedTypeId", trackedFeed, "plannedQuantity", 10,
                "scheduledTime", "08:00:00", "startDate", "2026-09-01", "endDate", "2026-09-02",
                "frequency", "DAILY", "durationMinutes", 30), 201).path("id").asText();
        String log1 = write(owner, "/daily-feed-logs", Map.of(
                "productionBatchId", batch, "feedTypeId", trackedFeed, "scheduleId", sched1,
                "occurrenceAt", "2026-09-01T08:00:00", "actualQuantity", 10, "fedAt", "2026-09-01T08:15:00"), 201)
                .path("id").asText();
        assertThat(read(owner, "/stock-items/FEED/" + trackedFeed).path("onHandQuantity").decimalValue())
                .isEqualByComparingTo("40");
        change(owner, "/feeding-schedules/" + sched1, Map.of("status", "CANCELLED"), 200);
        write(owner, "/daily-feed-logs/" + log1 + "/void", Map.of("reason", "Scale misread"), 200);
        String rep1 = write(owner, "/daily-feed-logs/" + log1 + "/replace",
                Map.of("actualQuantity", 9, "fedAt", "2026-09-01T08:20:00", "reason", "Corrected to 9 kg"), 201)
                .path("id").asText();
        assertThat(read(owner, "/stock-items/FEED/" + trackedFeed).path("onHandQuantity").decimalValue())
                .isEqualByComparingTo("40");

        // Linked physical return reduces net prior issued: return 3 kg from rep1/log1 chain (40 -> 43), then excess debits delta.
        long vAfterRep1 = read(owner, "/stock-items/FEED/" + trackedFeed).path("version").asLong();
        write(owner, "/stock-items/FEED/" + trackedFeed + "/physical-return", Map.of(
                "expectedVersion", vAfterRep1, "quantity", 3, "reason", "Returned leftover bag",
                "sourceType", "DAILY_FEED_LOG", "sourceId", log1), 200);
        assertThat(read(owner, "/stock-items/FEED/" + trackedFeed).path("onHandQuantity").decimalValue())
                .isEqualByComparingTo("43");

        // Second void+replace on rep1 for 12 kg: net prior issued on chain = 10 - 3 = 7, so only +5 deducted (43 -> 38).
        write(owner, "/daily-feed-logs/" + rep1 + "/void", Map.of("reason", "Second count"), 200);
        write(owner, "/daily-feed-logs/" + rep1 + "/replace",
                Map.of("actualQuantity", 12, "fedAt", "2026-09-01T08:25:00", "reason", "Actually 12 kg"), 201);
        assertThat(read(owner, "/stock-items/FEED/" + trackedFeed).path("onHandQuantity").decimalValue())
                .isEqualByComparingTo("38");

        // Pre-cutover untracked feed log remains exempt from automatic stock deduction when replaced after activation.
        String preCutoverFeed = write(owner, "/feed-types",
                Map.of("name", "Legacy Silage", "unit", "kg", "referencePrice", 4), 201).path("id").asText();
        String sched2 = write(owner, "/feeding-schedules", Map.of(
                "productionBatchId", batch, "feedTypeId", preCutoverFeed, "plannedQuantity", 10,
                "scheduledTime", "09:00:00", "startDate", "2026-09-01", "endDate", "2026-09-02",
                "frequency", "DAILY", "durationMinutes", 30), 201).path("id").asText();
        String legacyLog = write(owner, "/daily-feed-logs", Map.of(
                "productionBatchId", batch, "feedTypeId", preCutoverFeed, "scheduleId", sched2,
                "occurrenceAt", "2026-09-01T09:00:00", "actualQuantity", 10, "fedAt", "2026-09-01T09:10:00"), 201)
                .path("id").asText();
        change(owner, "/feeding-schedules/" + sched2, Map.of("status", "CANCELLED"), 200);
        write(owner, "/daily-feed-logs/" + legacyLog + "/void", Map.of("reason", "Legacy void"), 200);
        write(owner, "/stock-items/activate", Map.of(
                "itemKind", "FEED", "itemId", preCutoverFeed, "openingBalance", 30,
                "lowStockThreshold", 5, "reason", "Cutover tracking"), 201);
        write(owner, "/daily-feed-logs/" + legacyLog + "/replace",
                Map.of("actualQuantity", 12, "fedAt", "2026-09-01T09:15:00", "reason", "Post-cutover replacement of pre-cutover log"), 201);
        assertThat(read(owner, "/stock-items/FEED/" + preCutoverFeed).path("onHandQuantity").decimalValue())
                .isEqualByComparingTo("30");
    }

    @Test
    void treatmentVoidWithdrawalGuardAndLinkedPhysicalReturnBalanceCap() throws Exception {
        TestActor owner = createOwner();
        String barn = write(owner, "/barns", Map.of("name", "Barn-T", "capacity", 10), 201).path("id").asText();
        String cattle = cattle(owner, barn, null);

        // Zero-day medication WITH stock consumption CAN be voided and leaves stock untouched.
        String zeroDayMed = write(owner, "/medications", Map.of(
                "name", "Vitamin Zero", "dosageForm", "Liquid", "unit", "ml",
                "basicInstructions", "Support", "withdrawalPeriodDays", 0, "referencePrice", 10), 201).path("id").asText();
        write(owner, "/stock-items/activate", Map.of(
                "itemKind", "MEDICATION", "itemId", zeroDayMed, "openingBalance", 20,
                "lowStockThreshold", 2, "reason", "Stock up"), 201);
        String zeroTx = write(owner, "/treatment-records", Map.of(
                "cattleId", cattle, "medicationId", zeroDayMed, "quantityUsed", 4,
                "conditionDescription", "Mild stress", "dosage", "4 ml", "startedAt", "2026-09-01T10:00:00"), 201)
                .path("id").asText();
        assertThat(read(owner, "/stock-items/MEDICATION/" + zeroDayMed).path("onHandQuantity").decimalValue())
                .isEqualByComparingTo("16");
        write(owner, "/treatment-records/" + zeroTx + "/void",
                Map.of("expectedVersion", 0, "reason", "Zero-day wrong entry"), 200);
        assertThat(read(owner, "/stock-items/MEDICATION/" + zeroDayMed).path("onHandQuantity").decimalValue())
                .isEqualByComparingTo("16");

        // Linked PHYSICAL_RETURN up to issued amount (4) succeeds, while exceeding remaining balance fails 409.
        long v1 = read(owner, "/stock-items/MEDICATION/" + zeroDayMed).path("version").asLong();
        write(owner, "/stock-items/MEDICATION/" + zeroDayMed + "/physical-return", Map.of(
                "expectedVersion", v1, "quantity", 3, "reason", "Returned unopened vial",
                "sourceType", "TREATMENT_RECORD", "sourceId", zeroTx), 200);
        assertThat(read(owner, "/stock-items/MEDICATION/" + zeroDayMed).path("onHandQuantity").decimalValue())
                .isEqualByComparingTo("19");
        long v2 = read(owner, "/stock-items/MEDICATION/" + zeroDayMed).path("version").asLong();
        write(owner, "/stock-items/MEDICATION/" + zeroDayMed + "/physical-return", Map.of(
                "expectedVersion", v2, "quantity", 2, "reason", "Over-return attempt",
                "sourceType", "TREATMENT_RECORD", "sourceId", zeroTx), 409);

        // Unrelated/untracked sourceId for linked PHYSICAL_RETURN fails 409.
        write(owner, "/stock-items/MEDICATION/" + zeroDayMed + "/physical-return", Map.of(
                "expectedVersion", v2, "quantity", 1, "reason", "Unknown treatment",
                "sourceType", "TREATMENT_RECORD", "sourceId", UUID.randomUUID()), 409);

        // Medication with positive or null/unknown withdrawalPeriodDays AND stock consumption blocks void with 409.
        String withdrawalMed = write(owner, "/medications", Map.of(
                "name", "Antibiotic Risk", "dosageForm", "Liquid", "unit", "ml",
                "basicInstructions", "Careful", "withdrawalPeriodDays", 3, "referencePrice", 10), 201).path("id").asText();
        write(owner, "/stock-items/activate", Map.of(
                "itemKind", "MEDICATION", "itemId", withdrawalMed, "openingBalance", 15,
                "lowStockThreshold", 2, "reason", "Stock up"), 201);
        String activeRiskTx = write(owner, "/treatment-records", Map.of(
                "cattleId", cattle, "medicationId", withdrawalMed, "quantityUsed", 5,
                "conditionDescription", "Infection", "dosage", "5 ml", "startedAt", "2026-09-01T11:00:00"), 201)
                .path("id").asText();
        write(owner, "/treatment-records/" + activeRiskTx + "/void",
                Map.of("expectedVersion", 0, "reason", "Should be blocked"), 409);

        String legacyNullWithdrawalTx = write(owner, "/treatment-records", Map.of(
                "cattleId", cattle, "medicationId", withdrawalMed, "quantityUsed", 2,
                "conditionDescription", "Legacy unknown withdrawal", "dosage", "2 ml", "startedAt", "2026-09-01T12:00:00"), 201)
                .path("id").asText();
        jdbc.update("UPDATE treatment_records SET withdrawal_period_days = NULL WHERE id = ?", UUID.fromString(legacyNullWithdrawalTx));
        write(owner, "/treatment-records/" + legacyNullWithdrawalTx + "/void",
                Map.of("expectedVersion", 0, "reason", "Null withdrawal must also be blocked"), 409);
    }

    private TestActor createOwner() throws Exception {
        String name = "stockh_" + UUID.randomUUID().toString().replace("-", "");
        JsonNode data = send(null, post("/test/farms").with(r -> {
            r.setRemoteAddr(name);
            return r;
        }), UUID.randomUUID().toString(), Map.of(
                "username", name, "email", name + "@example.test",
                "password", "StrongPass!123", "farmName", name), 201);
        return new TestActor(
                UUID.fromString(data.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(data.at("/user/id").asText()),
                "Bearer " + data.path("token").asText());
    }

    private String cattle(TestActor owner, String barn, String batch) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of(
                "code", "SH-" + UUID.randomUUID().toString().substring(0, 8),
                "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01",
                "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000,
                "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"));
        body.put("barnId", barn);
        if (batch != null) {
            body.put("productionBatchId", batch);
        }
        return write(owner, "/cattle", body, 201).path("id").asText();
    }

    private JsonNode write(TestActor actor, String route, Object body, int expected) throws Exception {
        return send(actor, post(route), UUID.randomUUID().toString(), body, expected);
    }

    private JsonNode change(TestActor actor, String route, Object body, int expected) throws Exception {
        return send(actor, patch(route), UUID.randomUUID().toString(), body, expected);
    }

    private JsonNode read(TestActor actor, String route) throws Exception {
        return send(actor, get(route), UUID.randomUUID().toString(), null, 200);
    }

    private JsonNode send(TestActor actor, MockHttpServletRequestBuilder request, String key, Object body, int expected)
            throws Exception {
        if (actor != null) {
            request.header("Authorization", actor.token())
                    .header("X-Farm-Id", actor.farm())
                    .with(r -> {
                        r.setRemoteAddr(actor.user().toString());
                        return r;
                    });
        }
        request.header("Idempotency-Key", key);
        if (body != null) {
            request.contentType("application/json").content(json.writeValueAsString(body));
        }
        return json.readTree(mvc.perform(request).andExpect(status().is(expected))
                .andReturn().getResponse().getContentAsString()).path("data");
    }
}
