package com.smartcattle.core_service.integration.reporting;

import com.smartcattle.core_service.domain.agent.advice.AgentAdviceGrounding;
import com.smartcattle.core_service.domain.agent.advice.AgentAdviceSourcePolicy;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations;
import com.smartcattle.core_service.domain.business_tool.api.SourceRef;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Context;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolCatalog;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolReadDispatcher;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EnforcementMode;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionPolicyProperties;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.catalog.LotFixtures;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@Import(FatteningSummaryIntegrationTest.Endpoints.class)
class FatteningSummaryIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final String TOOL_ENDPOINT = "/test/fattening-tool/read";
    private static final String FROM = "2026-01-10T00:00:00";
    private static final String TO = "2026-01-20T00:00:00";

    @DynamicPropertySource
    static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }

    @AfterAll
    static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Autowired BusinessToolCatalog catalog;
    @Autowired AgentAdviceGrounding grounding;
    @Autowired AgentAdviceSourcePolicy sourcePolicy;
    @Autowired SubscriptionFeatureGuard subscriptionGuard;
    @Autowired MeterRegistry metrics;

    record ReadCall(String name, JsonNode arguments, Boolean list) { }

    @TestConfiguration(proxyBeanMethods = false)
    static class Endpoints {
        @Bean FatteningToolController fatteningToolController(BusinessToolReadDispatcher dispatcher) {
            return new FatteningToolController(dispatcher);
        }
    }

    @RestController
    static class FatteningToolController {
        private final BusinessToolReadDispatcher dispatcher;
        FatteningToolController(BusinessToolReadDispatcher dispatcher) { this.dispatcher = dispatcher; }

        @PostMapping(TOOL_ENDPOINT)
        Object call(@AuthenticationPrincipal User actor, @RequestHeader("X-Farm-Id") UUID farm, @RequestBody ReadCall req) {
            Context context = new Context(actor.getId(), farm, "fattening-test", Set.of("mcp.read"));
            return Boolean.TRUE.equals(req.list()) ? dispatcher.list(context)
                    : dispatcher.read(context, req.name(), req.arguments());
        }
    }

    @Test
    void fcrIsRefusedOnABasicPlanInEnforce() throws Exception {
        UUID batch = batch(actor);
        plan(false);
        inMode(EnforcementMode.ENFORCE, () -> {
            mvc.perform(as(get("/production-batches/" + batch + "/fcr")
                            .queryParam("from", FROM).queryParam("to", TO), actor))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FEATURE_NOT_INCLUDED"));
            for (String tool : List.of("fcr.summary", "fattening.summary")) {
                callTool(actor, new ReadCall(tool,
                        json.valueToTree(Map.of("resourceId", batch.toString(), "from", FROM, "to", TO)), false), 403);
            }
        });
    }

    @Test
    void lotProfitIsRefusedOnABasicPlanInEnforce() throws Exception {
        UUID batch = batch(actor);
        plan(false);
        inMode(EnforcementMode.ENFORCE, () -> mvc.perform(as(get("/production-batches/" + batch + "/economics"), actor))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FEATURE_NOT_INCLUDED")));
    }

    @Test
    void basicPlanStillSeesLotCowsWithoutMoney() throws Exception {
        UUID batch = batch(actor);
        UUID cow = cattle(actor, batch, 200);
        growth(actor, cow, "2026-01-11T00:00:00", 230);
        plan(false);
        inMode(EnforcementMode.ENFORCE, () -> {
            String path = "/production-batches/" + batch + "/herd";
            mvc.perform(as(get(path), actor)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.cows.length()").value(1))
                    .andExpect(jsonPath("$.data.cows[0].cattleId").value(cow.toString()))
                    .andExpect(jsonPath("$.data.cows[0].intakeWeightKg").value(200))
                    .andExpect(jsonPath("$.data.cows[0].lastWeightKg").value(230))
                    .andExpect(jsonPath("$.data.cows[0].adgKgPerDay").value(3))
                    .andExpect(jsonPath("$.data.cows[0].status").value("ACTIVE"))
                    .andExpect(jsonPath("$.data.cows[0].purchasePrice").doesNotHaveJsonPath())
                    .andExpect(jsonPath("$.data.cows[0].saleAmount").doesNotHaveJsonPath())
                    .andExpect(jsonPath("$.data.cows[0].salePricePerKg").doesNotHaveJsonPath())
                    .andExpect(jsonPath("$.data.cows[0].sharedCost").doesNotHaveJsonPath())
                    .andExpect(jsonPath("$.data.cows[0].directCost").doesNotHaveJsonPath())
                    .andExpect(jsonPath("$.data.priceHistory").doesNotHaveJsonPath());
            mvc.perform(as(get("/production-batches/" + UUID.randomUUID() + "/herd"), actor))
                    .andExpect(status().isNotFound());
        });
    }

    @Test
    void observeModeNeverBlocks() throws Exception {
        UUID batch = batch(actor);
        plan(false);
        var metric = metrics.counter("smartcattle.subscription.would_deny", "reason", "FEATURE_NOT_INCLUDED",
                "target", "FCR_REPORT");
        double before = metric.count();
        inMode(EnforcementMode.OBSERVE, () -> mvc.perform(as(get("/production-batches/" + batch + "/fcr")
                        .queryParam("from", FROM).queryParam("to", TO), actor)).andExpect(status().isOk()));
        assertThat(metric.count()).isEqualTo(before + 1);
    }

    @Test
    void paidPlanStillSeesReports() throws Exception {
        UUID batch = batch(actor);
        plan(true);
        inMode(EnforcementMode.ENFORCE, () -> {
            mvc.perform(as(get("/production-batches/" + batch + "/fattening")
                    .queryParam("from", FROM).queryParam("to", TO), actor)).andExpect(status().isOk());
            mvc.perform(as(get("/production-batches/" + batch + "/economics"), actor)).andExpect(status().isOk());
        });
    }

    private void plan(boolean paid) {
        plan(actor, paid);
    }

    private void plan(Actor account, boolean paid) {
        int updated = jdbc.update("""
                UPDATE owner_plan_terms t
                SET herd_size=CASE WHEN ? THEN 200 ELSE o.cows END,
                    price_vnd=CASE WHEN ? THEN 3490000 ELSE 0 END,
                    expires_at=CASE WHEN ? THEN now()+INTERVAL '353 days' END,
                    policy_snapshot=CASE WHEN ? THEN '{"schemaVersion":3,"capabilities":["FCR_REPORT","LOT_PROFIT"],
                      "limits":{"activeCattle":200,"workerSeats":7,"aiAgentMonthly":0,"aiVisionMonthly":0,"farms":3}}'::jsonb
                    ELSE o.policy END,
                    policy_revision=o.revision
                FROM owner_free_offer o WHERE t.owner_user_id=? AND t.price_vnd=0 AND t.converted_at IS NULL
                """, paid, paid, paid, paid, account.user());
        assertThat(updated).isEqualTo(1);
    }

    private void inMode(EnforcementMode mode, org.junit.jupiter.api.function.Executable work) throws Exception {
        var target = AopTestUtils.getUltimateTargetObject(subscriptionGuard);
        Object before = ReflectionTestUtils.getField(target, "properties");
        ReflectionTestUtils.setField(target, "properties", new SubscriptionPolicyProperties(mode));
        try {
            org.junit.jupiter.api.Assertions.assertDoesNotThrow(work);
        } finally {
            ReflectionTestUtils.setField(target, "properties", before);
        }
    }

    @Test
    void ownerReadsCompositeFatteningSummaryAcrossRestToolAndGroundingWhileWorkerRemainsForbidden() throws Exception {
        UUID batch = batch(actor);
        plan(true);
        UUID c1 = cattle(actor, batch, 200);
        UUID c2 = cattle(actor, batch, 220);

        growth(actor, c1, "2026-01-10T00:00:00", 200);
        growth(actor, c1, "2026-01-20T00:00:00", 230);
        growth(actor, c2, "2026-01-10T00:00:00", 220);
        growth(actor, c2, "2026-01-20T00:00:00", 250);

        // One converted feed log + one unconverted bag feed log + health + medication treatment (known & unknown prices)
        UUID bagFeed = createFeedType(actor, "Concentrate", "bag", null, 50000);
        UUID kgFeed = createFeedType(actor, "Silage", "kg", 1, 5000);
        feedLog(actor, batch, kgFeed, "2026-01-12T08:00:00", "300");
        feedLog(actor, batch, bagFeed, "2026-01-13T08:00:00", "2");
        confirmFeed(actor, batch);

        healthRecord(actor, c1, "2026-01-14T09:00:00", "SEVERE");
        UUID med = UUID.fromString(write(actor, "/medications", Map.of("name", "Med-Fat", "dosageForm", "Liquid",
                "unit", "ml", "basicInstructions", "PO", "withdrawalPeriodDays", 0, "referencePrice", 10000), 201).path("id").asString());
        treatment(actor, c1, med, "2026-01-14T10:00:00", 5, 10000);
        treatment(actor, c2, null, "2026-01-15T10:00:00", null, null);

        // REST summary succeeds for Owner
        JsonNode rest = json.readTree(mvc.perform(as(get("/production-batches/" + batch + "/fattening")
                        .queryParam("from", FROM).queryParam("to", TO), actor))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");

        assertThat(rest.at("/herd/currentActiveHeadcount").asLong()).isEqualTo(2);
        assertThat(rest.at("/herd/windowMemberCount").asLong()).isEqualTo(2);
        assertThat(rest.at("/herd/denominatorRule").asString()).isEqualTo("BATCH_MEMBERSHIPS_OVERLAPPING_WINDOW");
        assertThat(rest.at("/fcr/fcr").isNull()).isTrue();
        assertThat(rest.at("/fcr/reasons").toString()).contains("INCOMPATIBLE_FEED_UNIT");
        assertThat(rest.at("/feeding/activeLogCount").asLong()).isEqualTo(2);
        assertThat(rest.at("/feeding/convertedLogCount").asLong()).isEqualTo(1);
        assertThat(rest.at("/feeding/unconvertedLogCount").asLong()).isEqualTo(1);
        assertThat(rest.at("/feeding/knownQuantityKg").decimalValue()).isEqualByComparingTo("300");
        assertThat(rest.at("/feeding/recordedFeedCost").decimalValue()).isEqualByComparingTo("1600000");
        assertThat(rest.at("/health/observationCount").asLong()).isEqualTo(1);
        assertThat(rest.at("/health/severeObservationCount").asLong()).isEqualTo(1);
        assertThat(rest.at("/health/treatmentCount").asLong()).isEqualTo(2);
        assertThat(rest.at("/health/recordedTreatmentCost").decimalValue()).isEqualByComparingTo("50000");
        assertThat(rest.at("/health/unknownPriceTreatmentCount").asLong()).isEqualTo(1);
        assertThat(rest.at("/health/experimentalHealthIndexExcluded").asBoolean()).isTrue();
        assertThat(rest.at("/health/experimentalHealthLimitation").asString()).isEqualTo("EXPERIMENTAL_HEALTH_INDEX_NOT_CLINICAL");
        assertThat(rest.at("/financial/interpretation").asString()).isEqualTo("IDENTIFIED_PERIOD_DIFFERENCE_NOT_PROFIT");
        assertThat(rest.at("/financial/identifiedExpenses").decimalValue()).isEqualByComparingTo("1650000"); // 1_600_000 feed + 50_000 med inside [from, to); intake on 2026-01-01 outside period

        // Worker forbidden on REST and Agent/MCP read discovery & execution
        Actor worker = worker(actor);
        mvc.perform(as(get("/production-batches/" + batch + "/fattening")
                        .queryParam("from", FROM).queryParam("to", TO), worker))
                .andExpect(status().isForbidden());

        JsonNode ownerTools = callTool(actor, new ReadCall(null, null, true), 200);
        JsonNode workerTools = callTool(worker, new ReadCall(null, null, true), 200);
        assertThat(ownerTools.toString()).contains("\"fattening.summary\"");
        assertThat(workerTools.toString()).doesNotContain("\"fattening.summary\"");

        callTool(worker, new ReadCall("fattening.summary",
                json.valueToTree(Map.of("resourceId", batch.toString(), "from", FROM, "to", TO)), false), 403);

        JsonNode toolResult = callTool(actor, new ReadCall("fattening.summary",
                json.valueToTree(Map.of("resourceId", batch.toString(), "from", FROM, "to", TO)), false), 200);
        assertThat(toolResult.at("/data/feeding/unconvertedLogCount").asLong()).isEqualTo(1);
        assertThat(toolResult.at("/data/health/experimentalHealthLimitation").asString())
                .isEqualTo("EXPERIMENTAL_HEALTH_INDEX_NOT_CLINICAL");

        // Cross-farm batch returns 404
        Actor other = owner();
        plan(other, true);
        mvc.perform(as(get("/production-batches/" + batch + "/fattening")
                        .queryParam("from", FROM).queryParam("to", TO), other))
                .andExpect(status().isNotFound());

        // Validation: invalid window (>366 days or inverted or future)
        mvc.perform(as(get("/production-batches/" + batch + "/fattening")
                        .queryParam("from", TO).queryParam("to", FROM), actor))
                .andExpect(status().isBadRequest());
        mvc.perform(as(get("/production-batches/" + batch + "/fattening")
                        .queryParam("from", "2090-01-01T00:00:00").queryParam("to", "2090-01-02T00:00:00"), actor))
                .andExpect(status().isBadRequest());

        // Advice grounding projection & visibility fence
        var intent = new AgentIntent(ReplyKind.READ, "fattening.summary", batch.toString(), null, FROM, TO, null, null, null);
        @SuppressWarnings("unchecked")
        Map<String, Object> dataMap = json.convertValue(toolResult.path("data"), Map.class);
        var grounded = grounding.project(actor.farm(), intent,
                new BusinessReadOperations.Result("fattening.summary", "ok", dataMap,
                        List.of(new SourceRef("PRODUCTION_BATCH", batch))),
                Instant.now());
        assertThat(grounded.limitations()).contains("EXPERIMENTAL_HEALTH_INDEX_NOT_CLINICAL");
        assertThat(grounded.sources()).containsExactly(new SourceRef("PRODUCTION_BATCH", batch));
        sourcePolicy.requireReadVisible(actor.farm(), actor.user(), "fattening.summary", dataMap, grounded.sources());
    }

    @Test
    void midWindowBatchTransferAttributesHealthEventsByEventTimestamp() throws Exception {
        plan(true);
        UUID batchA = batch(actor);
        UUID batchB = batch(actor);
        UUID cow = cattle(actor, batchA, 220);

        // Membership split: cow belongs to batchA in [2026-01-01, 2026-01-12) and batchB from 2026-01-12 onward.
        jdbc.update("UPDATE cattle_batch_memberships SET effective_to = '2026-01-12T00:00:00' WHERE cattle_id = ? AND production_batch_id = ?",
                cow, batchA);
        jdbc.update("INSERT INTO cattle_batch_memberships(id, farm_id, cattle_id, production_batch_id, effective_from, source) VALUES (?, ?, ?, ?, '2026-01-12T00:00:00', 'REASSIGN')",
                UUID.randomUUID(), actor.farm(), cow, batchB);
        jdbc.update("UPDATE cattle SET production_batch_id = ? WHERE id = ?", batchB, cow);

        UUID med = UUID.fromString(write(actor, "/medications", Map.of("name", "Med-Transfer", "dosageForm", "Liquid",
                "unit", "ml", "basicInstructions", "PO", "withdrawalPeriodDays", 0, "referencePrice", 10000), 201).path("id").asString());

        // Prior-batch health observation & treatment inside window [FROM, TO) before 2026-01-12 transfer.
        healthRecord(actor, cow, "2026-01-10T10:00:00", "SEVERE");
        treatment(actor, cow, med, "2026-01-11T10:00:00", 5, 10000);
        // Post-transfer health observation in batchB on 2026-01-14.
        healthRecord(actor, cow, "2026-01-14T10:00:00", "MILD");

        JsonNode summaryA = json.readTree(mvc.perform(as(get("/production-batches/" + batchA + "/fattening")
                        .queryParam("from", FROM).queryParam("to", TO), actor))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        assertThat(summaryA.at("/health/observationCount").asLong()).isEqualTo(1);
        assertThat(summaryA.at("/health/severeObservationCount").asLong()).isEqualTo(1);
        assertThat(summaryA.at("/health/treatmentCount").asLong()).isEqualTo(1);
        assertThat(summaryA.at("/health/recordedTreatmentCost").decimalValue()).isEqualByComparingTo("50000");

        JsonNode summaryB = json.readTree(mvc.perform(as(get("/production-batches/" + batchB + "/fattening")
                        .queryParam("from", FROM).queryParam("to", TO), actor))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        assertThat(summaryB.at("/health/observationCount").asLong()).isEqualTo(1);
        assertThat(summaryB.at("/health/severeObservationCount").asLong()).isZero();
        assertThat(summaryB.at("/health/treatmentCount").asLong()).isZero();
        assertThat(summaryB.at("/health/recordedTreatmentCost").decimalValue()).isEqualByComparingTo("0");
    }

    private Actor worker(Actor owner) throws Exception {
        Actor member = owner();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')",
                UUID.randomUUID(), owner.farm(), member.user());
        return new Actor(member.user(), owner.farm(), member.bearer());
    }

    private JsonNode callTool(Actor caller, ReadCall body, int expected) throws Exception {
        String raw = mvc.perform(as(post(TOOL_ENDPOINT), caller)
                        .contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return raw.isBlank() ? json.nullNode() : json.readTree(raw);
    }

    private JsonNode write(Actor caller, String path, Object body, int expected) throws Exception {
        return json.readTree(mvc.perform(as(post(path), caller).header("Idempotency-Key", UUID.randomUUID())
                        .contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString()).path("data");
    }

    private UUID batch(Actor caller) {
        return LotFixtures.existingLot(jdbc, caller.farm(),
                "FatBatch-" + UUID.randomUUID().toString().substring(0, 6), "2026-01-01");
    }

    private UUID cattle(Actor caller, UUID batch, int initialWeight) throws Exception {
        return UUID.fromString(write(caller, "/cattle", Map.of(
                "code", "F" + UUID.randomUUID().toString().substring(0, 8),
                "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01",
                "productionBatchId", batch, "source", "Purchased", "entryDate", "2026-01-01",
                "purchasePrice", 1000000, "initialWeightKg", initialWeight,
                "initialHealthStatus", "HEALTHY"), 201).path("id").asString());
    }

    private void growth(Actor caller, UUID cattle, String measuredAt, int weight) throws Exception {
        write(caller, "/cattle/" + cattle + "/growth-records",
                Map.of("measuredAt", measuredAt, "weightKg", weight), 201);
    }

    private UUID createFeedType(Actor caller, String name, String unit, Integer kgPerUnit, int refPrice) throws Exception {
        Map<String, Object> body = new java.util.HashMap<>(Map.of(
                "name", name + "-" + UUID.randomUUID().toString().substring(0, 5),
                "unit", unit, "referencePrice", refPrice));
        if (kgPerUnit != null) body.put("kgPerUnit", new BigDecimal(kgPerUnit));
        return UUID.fromString(write(caller, "/feed-types", body, 201).path("id").asString());
    }

    private void feedLog(Actor caller, UUID batch, UUID feedType, String fedAt, String qty) throws Exception {
        write(caller, "/daily-feed-logs", Map.of(
                "productionBatchId", batch, "feedTypeId", feedType, "fedAt", fedAt, "actualQuantity", new BigDecimal(qty)), 201);
    }

    private void confirmFeed(Actor caller, UUID batch) throws Exception {
        write(caller, "/production-batches/" + batch + "/feed-completeness-confirmations",
                Map.of("from", FROM, "to", TO, "confirmed", true), 201);
    }

    private void healthRecord(Actor caller, UUID cattle, String observedAt, String severity) throws Exception {
        write(caller, "/health-records", Map.of(
                "cattleId", cattle, "observedAt", observedAt, "symptoms", "Check", "severity", severity), 201);
    }

    private void treatment(Actor caller, UUID cattle, UUID medId, String startedAt, Integer qty, Integer price) throws Exception {
        Map<String, Object> body = new java.util.HashMap<>();
        body.put("cattleId", cattle);
        body.put("conditionDescription", "Care");
        body.put("dosage", medId == null ? "Physical" : "5ml");
        body.put("startedAt", startedAt);
        body.put("endedAt", startedAt);
        body.put("result", "Done");
        if (medId != null) body.put("medicationId", medId);
        if (qty != null) body.put("quantityUsed", qty);
        if (price != null) body.put("unitPrice", price);
        write(caller, "/treatment-records", body, 201);
    }
}
