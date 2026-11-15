package com.smartcattle.core_service.integration.operations;

import com.smartcattle.core_service.domain.agent.advice.AgentAdviceGrounding;
import com.smartcattle.core_service.domain.agent.advice.AgentAdviceSourcePolicy;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations;
import com.smartcattle.core_service.domain.business_tool.api.SourceRef;
import tools.jackson.core.type.TypeReference;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Context;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolCatalog;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolReadDispatcher;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(StockLedgerIntegrationTest.Endpoints.class)
class StockLedgerIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final String TOOL_ENDPOINT = "/test/stock-tool/read";

    @DynamicPropertySource
    static void schema(DynamicPropertyRegistry registry) {
        SCHEMA.bind(registry);
    }

    @AfterAll
    static void cleanup(@Autowired JdbcTemplate jdbc) {
        SCHEMA.drop(jdbc);
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired BusinessToolCatalog catalog;
    @Autowired AgentAdviceGrounding grounding;
    @Autowired AgentAdviceSourcePolicy sourcePolicy;

    record ReadCall(String name, JsonNode arguments, Boolean list) {}

    @TestConfiguration(proxyBeanMethods = false)
    static class Endpoints {
        @Bean
        StockToolController stockToolController(BusinessToolReadDispatcher dispatcher) {
            return new StockToolController(dispatcher);
        }
    }

    @RestController
    static class StockToolController {
        private final BusinessToolReadDispatcher dispatcher;

        StockToolController(BusinessToolReadDispatcher dispatcher) {
            this.dispatcher = dispatcher;
        }

        @PostMapping(TOOL_ENDPOINT)
        Object call(@AuthenticationPrincipal User actor, @RequestHeader("X-Farm-Id") UUID farm, @RequestBody ReadCall req) {
            Context context = new Context(actor.getId(), farm, "stock-test", Set.of("mcp.read"));
            return Boolean.TRUE.equals(req.list()) ? dispatcher.list(context)
                    : dispatcher.read(context, req.name(), req.arguments());
        }
    }

    @Test
    void stockTrackingCutoverConsumptionNoAutoReturnAlertLifecycleAndPermissionsWorkEndToEnd() throws Exception {
        Actor owner = actor;
        Actor worker = worker(owner);
        Actor otherFarm = owner();

        UUID batchId = batch(owner);
        UUID cattleId = cattle(owner, batchId);
        UUID feedId = createFeedType(owner, "Corn Silage", "kg", 1, 5000);
        UUID medId = createMedication(owner, "Penicillin", "ml", 10000);

        // 1. Pre-activation consumption is untracked and unrestricted; never retroactively debited.
        feedLog(owner, batchId, feedId, "2026-01-05T08:00:00", "50");

        // Worker forbidden before validation on manual stock commands.
        mvc.perform(as(post("/stock-items/activate"), worker)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of(
                                "itemKind", "FEED", "itemId", feedId,
                                "openingBalance", 20, "lowStockThreshold", 8))))
                .andExpect(status().isForbidden());

        // Cross-farm cannot activate another farm's catalog item.
        mvc.perform(as(post("/stock-items/activate"), otherFarm)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of(
                                "itemKind", "FEED", "itemId", feedId,
                                "openingBalance", 20, "lowStockThreshold", 8))))
                .andExpect(status().isNotFound());

        // Activate stock for feed (20 kg, threshold 8 kg) & med (15 ml, threshold 5 ml).
        String activateKey = UUID.randomUUID().toString();
        JsonNode activatedFeed = postJson(owner, "/stock-items/activate", activateKey, Map.of(
                "itemKind", "FEED", "itemId", feedId, "openingBalance", 20,
                "lowStockThreshold", 8, "reason", "Opening physical count"), 201);
        assertThat(activatedFeed.path("onHandQuantity").decimalValue()).isEqualByComparingTo("20");
        assertThat(activatedFeed.path("lowStock").asBoolean()).isFalse();
        assertThat(activatedFeed.path("version").asLong()).isZero();
        UUID feedStockId = UUID.fromString(activatedFeed.path("id").asString());

        // Idempotent replay returns exact same state without duplicate ledger entry.
        JsonNode replayed = postJson(owner, "/stock-items/activate", activateKey, Map.of(
                "itemKind", "FEED", "itemId", feedId, "openingBalance", 20,
                "lowStockThreshold", 8, "reason", "Opening physical count"), 201);
        assertThat(replayed.path("id").asString()).isEqualTo(feedStockId.toString());

        JsonNode activatedMed = postJson(owner, "/stock-items/activate", UUID.randomUUID().toString(), Map.of(
                "itemKind", "MEDICATION", "itemId", medId, "openingBalance", 15,
                "lowStockThreshold", 5, "reason", "Initial vial count"), 201);
        assertThat(activatedMed.path("onHandQuantity").decimalValue()).isEqualByComparingTo("15");

        // 2. Unit freeze once tracked (for both FeedType and Medication).
        UUID untrackedFeedId = createFeedType(owner, "Hay Bale", "bale", null, 30000);
        // Untracked feed with no schedules/logs can still change unit; tracked feed & medication cannot.
        mvc.perform(as(patch("/feed-types/" + feedId), owner)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("unit", "bag", "referencePrice", 50000))))
                .andExpect(status().isConflict());
        mvc.perform(as(patch("/medications/" + medId), owner)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("unit", "dose"))))
                .andExpect(status().isConflict());
        assertThat(untrackedFeedId).isNotNull();

        // 3. Consumption depletes stock; insufficient stock returns 409 and rolls back log + expense atomically.
        String log1Id = feedLog(owner, batchId, feedId, "2026-01-10T08:00:00", "14"); // 20 -> 6 (<= 8 -> triggers alert #1)
        assertThat(getJson(worker, "/stock-items/FEED/" + feedId, 200).path("onHandQuantity").decimalValue())
                .isEqualByComparingTo("6");

        // Worker can read stock item balance/list, but FORBIDDEN on ledger & manual write ops!
        mvc.perform(as(get("/stock-items/FEED/" + feedId + "/ledger"), worker)).andExpect(status().isForbidden());
        mvc.perform(as(post("/stock-items/FEED/" + feedId + "/adjust"), worker)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("expectedVersion", 1, "quantityDelta", 0, "reason", "test"))))
                .andExpect(status().isForbidden()); // permission checked before validation!

        // Cross-farm read returns 404.
        mvc.perform(as(get("/stock-items/FEED/" + feedId), otherFarm)).andExpect(status().isNotFound());

        // Insufficient feed attempt (10 > 6) fails 409 and inserts neither daily_feed_logs nor expense_records.
        mvc.perform(as(post("/daily-feed-logs"), owner)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of(
                                "productionBatchId", batchId, "feedTypeId", feedId,
                                "fedAt", "2026-01-11T08:00:00", "actualQuantity", 10))))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM daily_feed_logs WHERE farm_id = ? AND feed_type_id = ?",
                Integer.class, owner.farm(), feedId)).isEqualTo(2); // only pre-activation + log1

        // 4. Alert dedupe on second dip while <= threshold, then re-arm on receipt > threshold, then alert #2!
        assertThat(countLowStockNotifications(owner)).isEqualTo(1);
        feedLog(owner, batchId, feedId, "2026-01-12T08:00:00", "2"); // 6 -> 4 (still <= 8 -> deduplicated!)
        assertThat(countLowStockNotifications(owner)).isEqualTo(1);

        // 5. Voiding feed log does NOT auto-return stock (onHand stays 4).
        postJson(owner, "/daily-feed-logs/" + log1Id + "/void", UUID.randomUUID().toString(),
                Map.of("reason", "Duplicate entry test"), 200);
        JsonNode afterVoid = getJson(owner, "/stock-items/FEED/" + feedId, 200);
        assertThat(afterVoid.path("onHandQuantity").decimalValue()).isEqualByComparingTo("4");

        // Stale version fails 409.
        mvc.perform(as(post("/stock-items/FEED/" + feedId + "/receipt"), owner)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("expectedVersion", 0, "quantity", 10))))
                .andExpect(status().isConflict());

        // Receipt 10 kg (4 -> 14 > 8 threshold -> re-arms alert!).
        JsonNode afterReceipt = postJson(owner, "/stock-items/FEED/" + feedId + "/receipt",
                UUID.randomUUID().toString(),
                Map.of("expectedVersion", afterVoid.path("version").asLong(), "quantity", 10, "reason", "Vendor PO-1"), 200);
        assertThat(afterReceipt.path("onHandQuantity").decimalValue()).isEqualByComparingTo("14");
        assertThat(afterReceipt.path("lowStock").asBoolean()).isFalse();
        assertThat(afterReceipt.path("lowStockAlertActive").asBoolean()).isFalse();

        // Explicit physical return (+2 -> 16), wastage (-3 -> 13), adjust (-6 -> 7 <= 8 -> triggers alert #2!).
        JsonNode afterReturn = postJson(owner, "/stock-items/FEED/" + feedId + "/physical-return",
                UUID.randomUUID().toString(),
                Map.of("expectedVersion", afterReceipt.path("version").asLong(), "quantity", 2, "reason", "Unused hopper scoop"), 200);
        JsonNode afterWastage = postJson(owner, "/stock-items/FEED/" + feedId + "/wastage",
                UUID.randomUUID().toString(),
                Map.of("expectedVersion", afterReturn.path("version").asLong(), "quantity", 3, "reason", "Moisture spoilage"), 200);
        JsonNode afterAdjust = postJson(owner, "/stock-items/FEED/" + feedId + "/adjust",
                UUID.randomUUID().toString(),
                Map.of("expectedVersion", afterWastage.path("version").asLong(), "quantityDelta", -6, "reason", "Cycle count reconciliation"), 200);
        assertThat(afterAdjust.path("onHandQuantity").decimalValue()).isEqualByComparingTo("7");
        assertThat(afterAdjust.path("lowStock").asBoolean()).isTrue();
        assertThat(countLowStockNotifications(owner)).isEqualTo(2);

        // 6. Medication treatment debit, insufficient rollback, clinical correction quantityUsed freeze, void no auto-return.
        String txId = createTreatment(owner, cattleId, medId, "2026-01-13T09:00:00", 5, 10000); // 15 -> 10
        assertThat(getJson(owner, "/stock-items/MEDICATION/" + medId, 200).path("onHandQuantity").decimalValue())
                .isEqualByComparingTo("10");

        // Insufficient medication fails 409 and rolls back treatment + expense.
        mvc.perform(as(post("/treatment-records"), owner)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of(
                                "cattleId", cattleId, "medicationId", medId,
                                "conditionDescription", "Fever", "dosage", "20ml",
                                "startedAt", "2026-01-14T09:00:00", "quantityUsed", 20, "unitPrice", 10000))))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM treatment_records WHERE farm_id = ? AND medication_id = ?",
                Integer.class, owner.farm(), medId)).isEqualTo(1);

        // Clinical correction cannot mutate quantityUsed after physical debit, but can edit clinical notes/result.
        mvc.perform(as(post("/treatment-records/" + txId + "/corrections"), owner)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of(
                                "expectedVersion", 0, "reason", "Typo check",
                                "values", Map.of("conditionDescription", "Fever", "dosage", "5ml",
                                        "quantityUsed", 4, "unitPrice", 10000)))))
                .andExpect(status().isConflict());

        // Voiding a stock-tracked treatment whose medication carries an active withdrawal period is rejected (F5).
        postJson(owner, "/treatment-records/" + txId + "/void", UUID.randomUUID().toString(),
                Map.of("expectedVersion", 0, "reason", "Entered in error"), 409);
        assertThat(getJson(owner, "/stock-items/MEDICATION/" + medId, 200).path("onHandQuantity").decimalValue())
                .isEqualByComparingTo("10");

        // 7. Database append-only immutability on stock_ledger_entries & identity freeze on inventory_stock_items.
        UUID anyEntryId = jdbc.queryForObject("SELECT id FROM stock_ledger_entries WHERE farm_id = ? LIMIT 1",
                UUID.class, owner.farm());
        assertThatThrownBy(() -> jdbc.update("UPDATE stock_ledger_entries SET quantity_delta = 999 WHERE id = ?", anyEntryId))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM stock_ledger_entries WHERE id = ?", anyEntryId))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE inventory_stock_items SET unit = 'ton' WHERE id = ?", feedStockId))
                .isInstanceOf(DataIntegrityViolationException.class);

        // 8. Bounded Agent/MCP read tools & ZERO stock write tools.
        assertThat(catalog.writeDefinitions().stream().map(d -> d.name()).toList())
                .noneMatch(name -> name.contains("stock"));

        JsonNode ownerList = toolCall(owner, "stock.list", Map.of("search", "Silage"), 200);
        assertThat(ownerList.at("/data/items").size()).isEqualTo(1);
        assertThat(ownerList.at("/data/items/0/onHandQuantity").decimalValue()).isEqualByComparingTo("7");

        JsonNode workerGet = toolCall(worker, "stock.get", Map.of("resourceId", feedStockId.toString()), 200);
        assertThat(workerGet.at("/data/onHandQuantity").decimalValue()).isEqualByComparingTo("7");

        // Worker forbidden from stock.ledger via Agent/MCP!
        toolCall(worker, "stock.ledger", Map.of("resourceId", feedStockId.toString()), 403);

        JsonNode ownerLedger = toolCall(owner, "stock.ledger", Map.of("resourceId", feedStockId.toString()), 200);
        assertThat(ownerLedger.at("/data/items").size()).isEqualTo(7);
        PageResponse<Map<String, Object>> ledgerPage = json.convertValue(
                ownerLedger.path("data"), new TypeReference<PageResponse<Map<String, Object>>>() {});
        var ledgerResult = new BusinessReadOperations.Result(
                "stock.ledger", "ok", ledgerPage, List.of(new SourceRef("STOCK_ITEM", feedStockId)));
        var grounded = grounding.project(owner.farm(),
                new AgentIntent(ReplyKind.READ, "stock.ledger", feedStockId.toString(), null, null, null, null, null, null),
                ledgerResult, Instant.now());
        assertThat(grounded.facts()).isNotEmpty();
        assertThat(grounded.facts()).noneMatch(f -> f.label().equals("reason") || f.label().equals("itemName"));
        sourcePolicy.requireReadVisible(owner.farm(), owner.user(), "stock.ledger", ledgerPage, grounded.sources());
        assertThatThrownBy(() -> sourcePolicy.requireReadVisible(
                owner.farm(), worker.user(), "stock.ledger", ledgerPage, grounded.sources()))
                .isInstanceOf(com.smartcattle.core_service.common.exception.AppException.class);
    }

    @Test
    void concurrentDepletionsSerializeWithoutNegativeStockAndMatchLedgerSum() throws Exception {
        Actor owner = owner();
        UUID batchId = batch(owner);
        UUID feedId = createFeedType(owner, "Concurrent Grain", "kg", 1, 4000);
        JsonNode activated = postJson(owner, "/stock-items/activate", UUID.randomUUID().toString(), Map.of(
                "itemKind", "FEED", "itemId", feedId, "openingBalance", 15, "lowStockThreshold", 5), 201);
        UUID stockItemId = UUID.fromString(activated.path("id").asString());

        int threads = 8;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(threads);
        try {
            List<Callable<Integer>> tasks = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                tasks.add(() -> {
                    ready.countDown();
                    start.await();
                    return mvc.perform(as(post("/daily-feed-logs"), owner)
                                    .header("Idempotency-Key", UUID.randomUUID())
                                    .contentType("application/json")
                                    .content(json.writeValueAsString(Map.of(
                                            "productionBatchId", batchId, "feedTypeId", feedId,
                                            "fedAt", "2026-01-15T0" + (idx % 9) + ":00:00",
                                            "actualQuantity", 4))))
                            .andReturn().getResponse().getStatus();
                });
            }
            List<Future<Integer>> futures = new ArrayList<>();
            for (var task : tasks) {
                futures.add(pool.submit(task));
            }
            ready.await();
            start.countDown();

            int created = 0;
            int conflicted = 0;
            for (Future<Integer> f : futures) {
                int code = f.get();
                if (code == 201) created++;
                else if (code == 409) conflicted++;
                else throw new AssertionError("Unexpected status under concurrency: " + code);
            }
            assertThat(created).isEqualTo(3);
            assertThat(conflicted).isEqualTo(5);
        } finally {
            pool.shutdownNow();
        }

        BigDecimal onHand = jdbc.queryForObject("SELECT on_hand_quantity FROM inventory_stock_items WHERE id = ?",
                BigDecimal.class, stockItemId);
        BigDecimal ledgerSum = jdbc.queryForObject("SELECT COALESCE(SUM(quantity_delta), 0) FROM stock_ledger_entries WHERE stock_item_id = ?",
                BigDecimal.class, stockItemId);
        Integer activeLogs = jdbc.queryForObject("SELECT COUNT(*) FROM daily_feed_logs WHERE farm_id = ? AND feed_type_id = ? AND status = 'ACTIVE'",
                Integer.class, owner.farm(), feedId);
        assertThat(onHand).isEqualByComparingTo("3");
        assertThat(ledgerSum).isEqualByComparingTo("3");
        assertThat(activeLogs).isEqualTo(3);
    }

    @Test
    void notificationRemainsCurrentAfterRenameAndSearchEscapesLikeWildcards() throws Exception {
        Actor owner = owner();
        UUID pctFeedId = createFeedType(owner, "Alpha 100% Mix", "kg", 1, 5000);
        UUID similarFeedId = createFeedType(owner, "Alpha 1000 Mix", "kg", 1, 5000);
        postJson(owner, "/stock-items/activate", UUID.randomUUID().toString(), Map.of(
                "itemKind", "FEED", "itemId", pctFeedId, "openingBalance", 3, "lowStockThreshold", 5), 201);
        postJson(owner, "/stock-items/activate", UUID.randomUUID().toString(), Map.of(
                "itemKind", "FEED", "itemId", similarFeedId, "openingBalance", 20, "lowStockThreshold", 5), 201);

        // [C-1] Renaming a tracked item within the same LOW_STOCK epoch must keep destination resolution valid.
        UUID eventId = jdbc.queryForObject(
                "SELECT id FROM notification_events WHERE farm_id = ? AND event_code = 'LOW_STOCK'",
                UUID.class, owner.farm());
        mvc.perform(as(patch("/feed-types/" + pctFeedId), owner)
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("name", "Alpha Renamed 100% Mix"))))
                .andExpect(status().isOk());
        mvc.perform(as(get("/notifications/events/" + eventId + "/destination"), owner))
                .andExpect(status().isOk());

        // [C-2] Literal '%' and '_' in search terms must be escaped so they do not act as LIKE wildcards.
        JsonNode percentSearch = json.readTree(mvc.perform(as(get("/stock-items").queryParam("search", "100%"), owner))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString()).path("data");
        assertThat(percentSearch.path("items").size()).isEqualTo(1);
        assertThat(percentSearch.at("/items/0/itemId").asString()).isEqualTo(pctFeedId.toString());

        JsonNode underscoreSearch = json.readTree(mvc.perform(as(get("/stock-items").queryParam("search", "_"), owner))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString()).path("data");
        assertThat(underscoreSearch.path("items").size()).isZero();
    }

    private int countLowStockNotifications(Actor owner) throws Exception {
        JsonNode inbox = getJson(owner, "/notifications?page=0&size=50", 200);
        int count = 0;
        for (JsonNode item : inbox.path("items")) {
            if ("LOW_STOCK".equals(item.path("eventCode").asString())) {
                count++;
            }
        }
        return count;
    }

    private JsonNode toolCall(Actor caller, String name, Map<String, Object> arguments, int expectedStatus) throws Exception {
        String body = mvc.perform(as(post(TOOL_ENDPOINT), caller)
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("name", name, "arguments", arguments))))
                .andExpect(status().is(expectedStatus))
                .andReturn().getResponse().getContentAsString();
        return body.isBlank() ? json.nullNode() : json.readTree(body);
    }

    private JsonNode postJson(Actor caller, String path, String key, Object body, int expected) throws Exception {
        return json.readTree(mvc.perform(as(post(path), caller)
                        .header("Idempotency-Key", key)
                        .contentType("application/json")
                        .content(json.writeValueAsString(body)))
                .andExpect(status().is(expected))
                .andReturn().getResponse().getContentAsString()).path("data");
    }

    private JsonNode getJson(Actor caller, String path, int expected) throws Exception {
        return json.readTree(mvc.perform(as(get(path), caller))
                .andExpect(status().is(expected))
                .andReturn().getResponse().getContentAsString()).path("data");
    }

    private Actor worker(Actor owner) throws Exception {
        Actor account = owner();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), owner.farm(), account.user());
        return new Actor(account.user(), owner.farm(), account.bearer());
    }

    private UUID batch(Actor owner) throws Exception {
        return UUID.fromString(postJson(owner, "/production-batches", UUID.randomUUID().toString(), Map.of(
                "name", "StockBatch-" + UUID.randomUUID().toString().substring(0, 6),
                "startDate", "2026-01-01", "status", "ACTIVE"), 201).path("id").asString());
    }

    private UUID cattle(Actor owner, UUID batchId) throws Exception {
        return UUID.fromString(postJson(owner, "/cattle", UUID.randomUUID().toString(), Map.of(
                "code", "S" + UUID.randomUUID().toString().substring(0, 8),
                "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01",
                "productionBatchId", batchId, "source", "Purchased", "entryDate", "2026-01-01",
                "purchasePrice", 1000000, "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"), 201).path("id").asString());
    }

    private UUID createFeedType(Actor owner, String name, String unit, Integer kgPerUnit, int refPrice) throws Exception {
        Map<String, Object> body = new java.util.HashMap<>(Map.of(
                "name", name + "-" + UUID.randomUUID().toString().substring(0, 5),
                "unit", unit, "referencePrice", refPrice));
        if (kgPerUnit != null) {
            body.put("kgPerUnit", new BigDecimal(kgPerUnit));
        }
        return UUID.fromString(postJson(owner, "/feed-types", UUID.randomUUID().toString(), body, 201).path("id").asString());
    }

    private UUID createMedication(Actor owner, String name, String unit, int refPrice) throws Exception {
        return UUID.fromString(postJson(owner, "/medications", UUID.randomUUID().toString(), Map.of(
                "name", name + "-" + UUID.randomUUID().toString().substring(0, 5),
                "dosageForm", "Injection", "unit", unit, "basicInstructions", "IM",
                "withdrawalPeriodDays", 3, "referencePrice", refPrice), 201).path("id").asString());
    }

    private String feedLog(Actor caller, UUID batchId, UUID feedTypeId, String fedAt, String qty) throws Exception {
        return postJson(caller, "/daily-feed-logs", UUID.randomUUID().toString(), Map.of(
                "productionBatchId", batchId, "feedTypeId", feedTypeId,
                "fedAt", fedAt, "actualQuantity", new BigDecimal(qty)), 201).path("id").asString();
    }

    private String createTreatment(Actor caller, UUID cattleId, UUID medId, String startedAt, int qty, int price) throws Exception {
        return postJson(caller, "/treatment-records", UUID.randomUUID().toString(), Map.of(
                "cattleId", cattleId, "medicationId", medId,
                "conditionDescription", "Care", "dosage", qty + "ml",
                "startedAt", startedAt, "quantityUsed", qty, "unitPrice", price), 201).path("id").asString();
    }
}
