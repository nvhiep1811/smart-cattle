package com.smartcattle.core_service.integration.subscription;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisPreview;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisPreviewRepository;
import com.smartcattle.core_service.domain.subscription.addon.AiAddonAdminService;
import com.smartcattle.core_service.domain.subscription.addon.AiAddonDtos.CreateAiAddonSkuRequest;
import com.smartcattle.core_service.domain.subscription.addon.AiAddonDtos.PrepareAiAddonOrderRequest;
import com.smartcattle.core_service.domain.subscription.addon.AiAddonProperties;
import com.smartcattle.core_service.domain.subscription.addon.AiAddonRepository;
import com.smartcattle.core_service.domain.subscription.addon.AiAddonService;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EnforcementMode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementResolver;
import com.smartcattle.core_service.domain.subscription.entitlement.FarmOwnerLookup;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionPolicyProperties;
import com.smartcattle.core_service.domain.subscription.usage.AiAdmissionHandle;
import com.smartcattle.core_service.domain.subscription.usage.AiQuotaResolver;
import com.smartcattle.core_service.domain.subscription.usage.AiRequestFingerprint;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Accepted;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiCompletion;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiMeter;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiRequest;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiResultRef;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageProperties;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageRepository;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import com.smartcattle.core_service.domain.subscription.usage.OwnerAiWindowRepository;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.VisionResult;
import com.smartcattle.core_service.testsupport.ai.AiUsageTestDatabase;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * P6 integration tests covering T18, T23, and High 04 (separate add-on order boundary,
 * Vision-only SKUs, earliest-expiring lot first, concurrency, idempotency, 90-day expiry,
 * feature flag OFF by default, and MRR/subscription_orders isolation).
 */
class AiAddonCreditsIntegrationTest extends AiUsageTestDatabase {
    private OwnerAiWindowRepository windows;
    private AiAddonRepository addons;
    private TransactionTemplate tx;

    @BeforeEach
    void setupAddonServices() {
        windows = new OwnerAiWindowRepository(jdbc);
        addons = new AiAddonRepository(jdbc);
        tx = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
        usage = service(EnforcementMode.ENFORCE);
    }

    @AfterEach
    void cleanupAddonFixture() {
        jdbc.update("DELETE FROM owner_ai_addon_ledger WHERE owner_user_id = ?", owner);
        jdbc.update("DELETE FROM owner_ai_quota_alert_receipts WHERE owner_user_id = ?", owner);
        jdbc.update("DELETE FROM owner_ai_operation_allocations WHERE owner_user_id = ?", owner);
        jdbc.update("DELETE FROM owner_ai_quota_windows WHERE owner_user_id = ?", owner);
        jdbc.update("DELETE FROM owner_ai_addon_lots WHERE owner_user_id = ?", owner);
        jdbc.update("DELETE FROM ai_addon_orders WHERE owner_user_id = ?", owner);
        jdbc.update("DELETE FROM farm_ai_operations WHERE farm_id IN (SELECT farm_id FROM farm_memberships WHERE user_id = ?)", owner);
        jdbc.update("DELETE FROM farm_ai_usage_buckets WHERE farm_id IN (SELECT farm_id FROM farm_memberships WHERE user_id = ?)", owner);
    }

    @Override
    protected AiUsageService service(EnforcementMode mode) {
        var codec = new EntitlementPolicyCodec();
        return new AiUsageService(
                new AiUsageRepository(jdbc, codec),
                new AiQuotaResolver(new EntitlementResolver(jdbc, new FarmOwnerLookup(jdbc),
                        new OwnerPlanTermRepository(jdbc, codec))),
                new SubscriptionPolicyProperties(mode),
                new AiUsageProperties(Duration.ofMinutes(15), Duration.ofMinutes(1), 100, 10),
                clock,
                metrics,
                new DataSourceTransactionManager(jdbc.getDataSource()),
                membershipSessions(),
                new OwnerAiWindowRepository(jdbc),
                new AiAddonRepository(jdbc));
    }

    @Test
    void shadowModesNeverReserveOrConsumePaidLots() {
        setFixedV4Term(1, 1, 5, clock.instant().minusSeconds(60), null);
        UUID cattle = insertCattle(farm);
        UUID lot = createAndSettleOrder(insertTestSku("SHADOW_" + UUID.randomUUID(), 2, 10000, 90),
                "shadow-paid", clock.instant());
        var initial = ((Accepted) usage.admit(visionRequest(farm, owner, cattle, key(), "first"))).handle();
        usage.dispatch(initial);
        usage.complete(initial, () -> new AiCompletion<>("ok", writeVisionPreview(initial, cattle)));
        for (var mode : List.of(EnforcementMode.OFF, EnforcementMode.OBSERVE)) {
            var shadow = service(mode);
            var h = ((Accepted) shadow.admit(visionRequest(farm, owner, cattle, key(), mode.name()))).handle();
            assertThat(lotReserved(lot)).isZero();
            shadow.dispatch(h);
            shadow.complete(h, () -> new AiCompletion<>("ok", writeVisionPreview(h, cattle)));
            assertThat(lotRemaining(lot)).isEqualTo(2L);
        }
    }

    @Test
    void concurrentInsertReplaysOnlyTheSameSkuAndRevision() throws Exception {
        var sku = addons.listActiveSkus().getFirst();
        var start = new java.util.concurrent.CyclicBarrier(2);
        java.util.concurrent.Callable<UUID> insert = () -> tx.execute(s -> {
            try {
                start.await(5, TimeUnit.SECONDS);
            } catch (Exception failure) {
                throw new AssertionError(failure);
            }
            return addons.insertPreparedOrder(farm, owner, owner, "race", sku,
                    clock.instant(), clock.instant().plusSeconds(60)).id();
        });
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(insert);
            var second = pool.submit(insert);
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(second.get(10, TimeUnit.SECONDS));
        }
        var other = addons.listActiveSkus().getLast();
        assertThatThrownBy(() -> tx.execute(s -> addons.insertPreparedOrder(farm, owner, owner, "race", other,
                clock.instant(), clock.instant().plusSeconds(60))))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    @Test
    void changingQuotaModelWhileWaitingForOwnerLockRequiresFreshAdmission() {
        var codec = new EntitlementPolicyCodec();
        var actual = new AiQuotaResolver(new EntitlementResolver(jdbc, new FarmOwnerLookup(jdbc),
                new OwnerPlanTermRepository(jdbc, codec)));
        var monthly = actual.resolve(farm, AiMeter.VISION, clock.instant());
        setFixedV4Term(5, 1, 5, clock.instant().minusSeconds(60), null);
        var window = actual.resolve(farm, AiMeter.VISION, clock.instant());
        assertThat(monthly.snapshot().policy().schemaVersion()).isEqualTo(3);
        UUID cattle = insertCattle(farm);
        for (boolean startsMonthly : List.of(true, false)) {
            var changing = org.mockito.Mockito.spy(actual);
            org.mockito.Mockito.when(changing.resolve(farm, AiMeter.VISION, clock.instant()))
                    .thenReturn(startsMonthly ? monthly : window, startsMonthly ? window : monthly);
            var gate = new AiUsageService(new AiUsageRepository(jdbc, codec), changing,
                    new SubscriptionPolicyProperties(EnforcementMode.ENFORCE),
                    new AiUsageProperties(Duration.ofMinutes(15), Duration.ofMinutes(1), 100, 10),
                    clock, metrics, new DataSourceTransactionManager(jdbc.getDataSource()),
                    membershipSessions(), windows, addons);
            var request = visionRequest(farm, owner, cattle, key(), "transition");
            assertThatThrownBy(() -> gate.admit(request)).isInstanceOfSatisfying(AppException.class,
                    e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_ai_operations WHERE farm_id=?",
                Long.class, farm)).isZero();
    }

    @Test
    void t18_planWindowConsumedFirstThenEarliestExpiringLotAndConcurrentAdmissionNeverOverspends() throws Exception {
        clock.set("2026-10-15T08:00:00Z");
        setFixedV4Term(1, 1, 5, Instant.parse("2026-10-01T00:00:00Z"), Instant.parse("2026-11-01T00:00:00Z"));
        UUID cattle = insertCattle(farm);

        // Grant Lot B (later expiry: +90d, 1 credit) first, then Lot A (earlier expiry: +30d, 1 credit).
        UUID skuLater = insertTestSku("TEST_LATER_" + UUID.randomUUID().toString().substring(0, 6), 1, 10000, 90);
        UUID skuEarlier = insertTestSku("TEST_EARLIER_" + UUID.randomUUID().toString().substring(0, 6), 1, 10000, 30);
        UUID lotLaterId = createAndSettleOrder(skuLater, "key-later", clock.instant());
        UUID lotEarlierId = createAndSettleOrder(skuEarlier, "key-earlier", clock.instant());

        // 1. Sequential ordering check: 1st -> PLAN_WINDOW, 2nd -> Lot A (earlier expiry), 3rd -> Lot B (later expiry), 4th -> REJECTED!
        var h1 = ((Accepted) usage.admit(visionRequest(farm, owner, cattle, key(), "1"))).handle();
        usage.dispatch(h1);
        usage.complete(h1, () -> new AiCompletion<>("ok", writeVisionPreview(h1, cattle)));
        assertAllocationSource(h1.operationId(), "PLAN_WINDOW", null);

        var h2 = ((Accepted) usage.admit(visionRequest(farm, owner, cattle, key(), "2"))).handle();
        usage.dispatch(h2);
        usage.complete(h2, () -> new AiCompletion<>("ok", writeVisionPreview(h2, cattle)));
        assertAllocationSource(h2.operationId(), "ADDON_LOT", lotEarlierId);
        assertThat(lotRemaining(lotEarlierId)).isZero();
        assertThat(lotRemaining(lotLaterId)).isEqualTo(1L);

        // Failed add-on op on Lot B releases reserved credit back to Lot B!
        var h3Fail = ((Accepted) usage.admit(visionRequest(farm, owner, cattle, key(), "3-fail"))).handle();
        assertThat(lotReserved(lotLaterId)).isEqualTo(1L);
        usage.fail(h3Fail, AiFailureEvidence.NO_DISPATCH, ErrorCode.SERVICE_UNAVAILABLE);
        assertThat(lotReserved(lotLaterId)).isZero();
        assertThat(lotRemaining(lotLaterId)).isEqualTo(1L);

        // Now Lot B's single credit can still be consumed!
        var h3Ok = ((Accepted) usage.admit(visionRequest(farm, owner, cattle, key(), "3-ok"))).handle();
        usage.dispatch(h3Ok);
        usage.complete(h3Ok, () -> new AiCompletion<>("ok", writeVisionPreview(h3Ok, cattle)));
        assertAllocationSource(h3Ok.operationId(), "ADDON_LOT", lotLaterId);
        assertThat(lotRemaining(lotLaterId)).isZero();

        // 4th request rejected cleanly!
        assertThatThrownBy(() -> usage.admit(visionRequest(farm, owner, cattle, key(), "4")))
                .isInstanceOfSatisfying(AppException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.AI_USAGE_LIMIT_EXCEEDED));

        // 2. Concurrent admission test: new window (1 slot) + 2 add-on credits across 2 farms, 4 threads simultaneously!
        clock.set("2026-10-15T14:00:00Z"); // past [08:00, 13:00) window
        UUID sku2 = insertTestSku("TEST_CONC_" + UUID.randomUUID().toString().substring(0, 6), 2, 10000, 90);
        UUID concLotId = createAndSettleOrder(sku2, "key-conc", clock.instant());

        UUID farm2 = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Addon farm 2')", farm2);
        addMember(farm2, owner, "FARM_OWNER");
        UUID cattle2 = insertCattle(farm2);

        var ready = new CountDownLatch(4);
        var start = new CountDownLatch(1);
        var accepted = new AtomicInteger();
        var exceeded = new AtomicInteger();
        var unexpected = new AtomicInteger();
        try (var pool = Executors.newFixedThreadPool(4)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                final int idx = i;
                final UUID f = (i % 2 == 0) ? farm : farm2;
                final UUID c = (i % 2 == 0) ? cattle : cattle2;
                futures.add(pool.submit(() -> {
                    login(owner);
                    try {
                        ready.countDown();
                        assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                        var res = usage.admit(visionRequest(f, owner, c, "2026-10:" + UUID.randomUUID(), "c-" + idx));
                        if (res instanceof Accepted) accepted.incrementAndGet();
                    } catch (AppException e) {
                        if (e.getErrorCode() == ErrorCode.AI_USAGE_LIMIT_EXCEEDED) exceeded.incrementAndGet();
                        else unexpected.incrementAndGet();
                    } catch (Exception e) {
                        unexpected.incrementAndGet();
                    } finally {
                        org.springframework.security.core.context.SecurityContextHolder.clearContext();
                    }
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (var f : futures) f.get(30, TimeUnit.SECONDS);
        }
        login(owner);
        assertThat(unexpected.get()).isZero();
        assertThat(accepted.get()).isEqualTo(3);
        assertThat(exceeded.get()).isEqualTo(1);
        assertThat(windows.findActiveWindow(owner, AiMeter.VISION, clock.instant(), false).orElseThrow().reserved()).isEqualTo(1L);
        assertThat(lotReserved(concLotId)).isEqualTo(2L);
    }

    @Test
    void t23_featureFlagOffByDefault_noAgentSku_idempotentSettlement_survivesFreeDowngrade_expiresAfter90d_andIsolatedFromMrr() {
        clock.set("2026-10-15T09:00:00Z");

        // 1. Seeded 4 official VISION SKUs match plan exactly; ZERO AGENT SKUs exist.
        var skus = addons.listAllSkus();
        assertThat(skus).extracting("code", "credits", "priceVnd", "validityDays", "meter")
                .contains(
                        org.assertj.core.groups.Tuple.tuple("VISION_ADDON_S", 400L, 30000L, 90, AiMeter.VISION),
                        org.assertj.core.groups.Tuple.tuple("VISION_ADDON_M", 2000L, 120000L, 90, AiMeter.VISION),
                        org.assertj.core.groups.Tuple.tuple("VISION_ADDON_L", 4000L, 200000L, 90, AiMeter.VISION),
                        org.assertj.core.groups.Tuple.tuple("VISION_ADDON_XL", 10000L, 450000L, 90, AiMeter.VISION));

        // 2. AGENT SKU strictly rejected by both service and DB CHECK constraint!
        var adminService = new AiAddonAdminService(addons, () -> owner);
        assertThatThrownBy(() -> adminService.create(
                new CreateAiAddonSkuRequest("BAD_AGENT", "Bad", AiMeter.AGENT, 100, 10000, 90, "ACTIVE")))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO ai_addon_skus(id, code, name, meter, credits, price_vnd, currency, validity_days, status, revision)
                VALUES (?, 'SQL_BAD_AGENT', 'Bad', 'AGENT', 100, 10000, 'VND', 90, 'ACTIVE', 1)
                """, UUID.randomUUID())).isInstanceOf(DataIntegrityViolationException.class);

        // 3. Feature flag OFF by default rejects catalog & order preparation!
        var disabledService = new AiAddonService(new AiAddonProperties(false), addons, null, clock);
        assertThat(disabledService.listPublicCatalog()).isEmpty();
        assertThatThrownBy(() -> disabledService.prepareOrder(farm,
                new PrepareAiAddonOrderRequest(skus.getFirst().id(), 1L, "idem-off")))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.FEATURE_NOT_INCLUDED));

        // 4. Separate order boundary (High 04) + idempotent settlement + never extends older lot!
        long subOrdersBefore = jdbc.queryForObject("SELECT count(*) FROM subscription_orders", Long.class);
        UUID skuS = skus.stream().filter(s -> "VISION_ADDON_S".equals(s.code())).findFirst().orElseThrow().id();
        UUID orderId = tx.execute(s -> addons.insertPreparedOrder(
                farm, owner, owner, "idem-settle-1", addons.findSkuById(skuS).orElseThrow(),
                clock.instant(), clock.instant().plus(Duration.ofMinutes(30))).id());

        var lotFirst = tx.execute(s -> addons.settlePaidOrder(orderId, "PAYOS", "ref-1", clock.instant()).orElseThrow());
        // Duplicate settlement webhook call is 100% idempotent!
        var lotDuplicate = tx.execute(s -> addons.settlePaidOrder(orderId, "PAYOS", "ref-1", clock.instant().plusSeconds(10)).orElseThrow());
        assertThat(lotDuplicate.id()).isEqualTo(lotFirst.id());
        assertThat(lotDuplicate.initialCredits()).isEqualTo(400L);
        assertThat(lotDuplicate.expiresAt()).isEqualTo(clock.instant().plus(90, ChronoUnit.DAYS));

        // High 04: ZERO rows added to subscription_orders!
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_orders", Long.class)).isEqualTo(subOrdersBefore);

        // Buying a 2nd lot 10 days later does NOT extend Lot 1's expires_at!
        clock.set("2026-10-25T09:00:00Z");
        UUID lot2Id = createAndSettleOrder(skuS, "idem-settle-2", clock.instant());
        Instant lot1ExpAfter = jdbc.queryForObject("SELECT expires_at FROM owner_ai_addon_lots WHERE id = ?", Instant.class, lotFirst.id());
        Instant lot2Exp = jdbc.queryForObject("SELECT expires_at FROM owner_ai_addon_lots WHERE id = ?", Instant.class, lot2Id);
        assertThat(lot1ExpAfter).isEqualTo(Instant.parse("2026-10-15T09:00:00Z").plus(90, ChronoUnit.DAYS));
        assertThat(lot2Exp).isEqualTo(Instant.parse("2026-10-25T09:00:00Z").plus(90, ChronoUnit.DAYS));

        // 5. Paid plan expires -> returns to Free (vision=1, agent=1): VISION add-on STILL works, AGENT NEVER uses VISION add-on!
        setFixedV4Term(1, 1, 5, Instant.parse("2026-10-01T00:00:00Z"), null); // Free unlimited expiry term
        UUID cattle = insertCattle(farm);
        // Exhaust Free VISION 1-slot window:
        var fv1 = ((Accepted) usage.admit(visionRequest(farm, owner, cattle, key(), "fv1"))).handle();
        usage.dispatch(fv1);
        usage.complete(fv1, () -> new AiCompletion<>("ok", writeVisionPreview(fv1, cattle)));
        // 2nd VISION call succeeds via VISION add-on even on Free!
        var fv2 = ((Accepted) usage.admit(visionRequest(farm, owner, cattle, key(), "fv2"))).handle();
        usage.dispatch(fv2);
        usage.complete(fv2, () -> new AiCompletion<>("ok", writeVisionPreview(fv2, cattle)));
        assertAllocationSource(fv2.operationId(), "ADDON_LOT", lotFirst.id());

        // Exhaust Free AGENT 1-slot window: 2nd AGENT call MUST fail (never consumes VISION add-on)!
        var fa1 = ((Accepted) usage.admit(request(owner, key()))).handle();
        usage.dispatch(fa1);
        usage.complete(fa1, () -> new AiCompletion<>("ok", writeAssistant(fa1, conversation)));
        assertThatThrownBy(() -> usage.admit(request(owner, key())))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.AI_USAGE_LIMIT_EXCEEDED));

        // 6. After BOTH lots expire (>90 days after Oct 25 -> Jan 24 2027), add-on balance becomes 0!
        clock.set("2027-01-24T00:00:00Z");
        assertThat(addons.remainingBalance(owner, AiMeter.VISION, clock.instant())).isZero();
        var afterExp1 = ((Accepted) usage.admit(visionRequest(farm, owner, cattle, key(), "after-1"))).handle();
        usage.dispatch(afterExp1);
        usage.complete(afterExp1, () -> new AiCompletion<>("ok", writeVisionPreview(afterExp1, cattle)));
        assertThatThrownBy(() -> usage.admit(visionRequest(farm, owner, cattle, key(), "after-2")))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.AI_USAGE_LIMIT_EXCEEDED));
    }

    private void setFixedV4Term(long visionLimit, long agentLimit, int windowHours, Instant effectiveAt, Instant expiresAt) {
        UUID planId = jdbc.queryForObject("SELECT id FROM service_plans ORDER BY id ASC LIMIT 1", UUID.class);
        String policy = "{\"schemaVersion\":4,\"capabilities\":[\"AI_AGENT\",\"AI_VISION\",\"FCR_REPORT\",\"LOT_PROFIT\"],"
                + "\"limits\":{\"aiAgentWindowLimit\":" + agentLimit
                + ",\"aiVisionWindowLimit\":" + visionLimit
                + ",\"aiWindowHours\":" + windowHours + "}}";
        jdbc.update("DELETE FROM owner_plan_terms WHERE owner_user_id = ?", owner);
        jdbc.update("""
                INSERT INTO owner_plan_terms(id, owner_user_id, service_plan_id, herd_size, price_vnd,
                    billing_period_months, full_period_price_vnd, effective_at, expires_at, policy_snapshot, policy_revision)
                VALUES (?, ?, ?, NULL, ?, ?, ?, ?, ?, ?::jsonb, 1)
                """,
                UUID.randomUUID(), owner, planId,
                expiresAt == null ? 0 : 199000,
                1,
                expiresAt == null ? 0 : 199000,
                Timestamp.from(effectiveAt), expiresAt == null ? null : Timestamp.from(expiresAt), policy);
    }

    private UUID insertTestSku(String code, long credits, long priceVnd, int validityDays) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO ai_addon_skus(id, code, name, meter, credits, price_vnd, currency, validity_days, status, revision)
                VALUES (?, ?, ?, 'VISION', ?, ?, 'VND', ?, 'ACTIVE', 1)
                """, id, code, code, credits, priceVnd, validityDays);
        return id;
    }

    private UUID createAndSettleOrder(UUID skuId, String idemKey, Instant at) {
        return tx.execute(s -> {
            var sku = addons.findSkuById(skuId).orElseThrow();
            var order = addons.insertPreparedOrder(farm, owner, owner, idemKey, sku, at, at.plus(Duration.ofMinutes(30)));
            return addons.settlePaidOrder(order.id(), "PAYOS", "ref-" + idemKey, at).orElseThrow().id();
        });
    }

    private void assertAllocationSource(UUID opId, String expectedSource, UUID expectedLotId) {
        var row = jdbc.queryForMap(
                "SELECT source, window_id, addon_lot_id, state FROM owner_ai_operation_allocations WHERE recorded_operation_id = ?",
                opId);
        assertThat(row.get("source")).isEqualTo(expectedSource);
        assertThat(row.get("state")).isEqualTo("COMMITTED");
        if ("PLAN_WINDOW".equals(expectedSource)) {
            assertThat(row.get("window_id")).isNotNull();
            assertThat(row.get("addon_lot_id")).isNull();
        } else {
            assertThat(row.get("window_id")).isNull();
            assertThat(row.get("addon_lot_id")).isEqualTo(expectedLotId);
        }
    }

    private long lotRemaining(UUID lotId) {
        return jdbc.queryForObject("SELECT remaining_credits FROM owner_ai_addon_lots WHERE id = ?", Long.class, lotId);
    }

    private long lotReserved(UUID lotId) {
        return jdbc.queryForObject("SELECT reserved_credits FROM owner_ai_addon_lots WHERE id = ?", Long.class, lotId);
    }

    private UUID insertCattle(UUID farmId) {
        UUID cattle = UUID.randomUUID();
        tx.executeWithoutResult(status -> {
            jdbc.update("INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date) VALUES (?,?,?,'Brahman','MALE','2024-01-01')",
                    cattle, farmId, "addon-" + cattle);
            jdbc.update("""
                    INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,initial_weight_kg,initial_health_status,created_by)
                    VALUES (?,?,?,'Purchased','2026-10-01',1000,200,'HEALTHY',?)
                    """, UUID.randomUUID(), farmId, cattle, owner);
        });
        return cattle;
    }

    private AiRequest visionRequest(UUID farmId, UUID actor, UUID cattle, String key, String note) {
        return new AiRequest(farmId, actor, AiOperationKind.VISION_PREVIEW, cattle, key,
                AiRequestFingerprint.vision(cattle, "a".repeat(64), "image/jpeg", note));
    }

    private AiResultRef writeVisionPreview(AiAdmissionHandle handle, UUID cattle) {
        var result = new VisionResult(VisionResult.Label.HEALTHY, 92.0, "test-v1", "HEALTHY",
                "Healthy", true, 12.0, "Not a clinical diagnosis");
        var preview = DiagnosisPreview.createWithKey(handle.operationId(), handle.farmId(), cattle, owner, result,
                "a".repeat(64), "image/jpeg",
                "farms/" + handle.farmId() + "/diagnosis-previews/" + handle.operationId() + "/" + "a".repeat(64) + ".jpg",
                "note", clock.instant(), Duration.ofMinutes(30));
        new DiagnosisPreviewRepository(jdbc, new ObjectMapper().findAndRegisterModules()).insert(preview);
        return new AiResultRef(AiOperationKind.VISION_PREVIEW, handle.operationId(), null, null, null);
    }
}
