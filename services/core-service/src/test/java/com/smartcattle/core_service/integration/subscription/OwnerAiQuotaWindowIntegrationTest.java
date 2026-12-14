package com.smartcattle.core_service.integration.subscription;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisPreview;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisPreviewRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EnforcementMode;
import com.smartcattle.core_service.integration.ai.VisionResult;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementResolver;
import com.smartcattle.core_service.domain.subscription.entitlement.FarmOwnerLookup;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionPolicyProperties;
import com.smartcattle.core_service.domain.subscription.usage.AiAdmissionHandle;
import com.smartcattle.core_service.domain.subscription.usage.AiQuotaResolver;
import com.smartcattle.core_service.domain.subscription.usage.AiRequestFingerprint;
import com.smartcattle.core_service.domain.subscription.usage.AiResultEvidenceReader;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Accepted;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiCompletion;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiMeter;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiRequest;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiResultRef;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Replay;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageProperties;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageRecoveryService;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageRepository;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import com.smartcattle.core_service.domain.subscription.usage.OwnerAiWindowRepository;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.testsupport.ai.AiUsageTestDatabase;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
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
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * P5 integration tests covering T15, T16, T17, T19 (+ High 03), T20, T22, and T24
 * for shared 5-hour fixed owner AI quota windows.
 */
class OwnerAiQuotaWindowIntegrationTest extends AiUsageTestDatabase {
    private OwnerAiWindowRepository windows;
    private AiUsageRecoveryService recovery;

    @BeforeEach
    void setupWindowServices() {
        windows = new OwnerAiWindowRepository(jdbc);
        var codec = new EntitlementPolicyCodec();
        recovery = new AiUsageRecoveryService(
                new AiUsageRepository(jdbc, codec),
                new AiResultEvidenceReader(jdbc),
                new AiUsageProperties(Duration.ofMinutes(15), Duration.ofMinutes(1), 100, 10),
                clock,
                metrics,
                new DataSourceTransactionManager(jdbc.getDataSource()),
                windows,
                null);
        usage = service(EnforcementMode.ENFORCE);
    }

    @AfterEach
    void cleanupOwnedWindowFixture() {
        jdbc.update("DELETE FROM owner_ai_quota_alert_receipts WHERE owner_user_id = ?", owner);
        jdbc.update("DELETE FROM owner_ai_operation_allocations WHERE owner_user_id = ?", owner);
        jdbc.update("DELETE FROM owner_ai_quota_windows WHERE owner_user_id = ?", owner);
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
                null);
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
                VALUES (?, ?, ?, NULL, 199000, 1, 199000, ?, ?, ?::jsonb, 1)
                """,
                UUID.randomUUID(), owner, planId,
                Timestamp.from(effectiveAt), expiresAt == null ? null : Timestamp.from(expiresAt), policy);
    }

    @Test
    void t15_lazyFixedWindowDoesNotExtendOnUsageAndMetersAreIndependent() {
        clock.set("2026-10-15T07:00:00Z");
        setFixedV4Term(20, 10, 5, Instant.parse("2026-10-01T00:00:00Z"), Instant.parse("2026-11-01T00:00:00Z"));

        // Before first use: no window exists.
        assertThat(windows.findActiveWindow(owner, AiMeter.VISION, clock.instant(), false)).isEmpty();
        assertThat(windows.findActiveWindow(owner, AiMeter.AGENT, clock.instant(), false)).isEmpty();

        // 07:00 first VISION use opens [07:00, 12:00).
        UUID cattle = insertCattle(farm);
        var v1 = ((Accepted) usage.admit(visionRequest(farm, owner, cattle, key(), "first"))).handle();
        usage.dispatch(v1);
        usage.complete(v1, () -> new AiCompletion<>("ok", writeVisionPreview(v1, cattle)));

        var visionWin1 = windows.findActiveWindow(owner, AiMeter.VISION, clock.instant(), false).orElseThrow();
        assertThat(visionWin1.start()).isEqualTo(Instant.parse("2026-10-15T07:00:00Z"));
        assertThat(visionWin1.end()).isEqualTo(Instant.parse("2026-10-15T12:00:00Z"));
        assertThat(visionWin1.used()).isEqualTo(1L);
        assertThat(visionWin1.reserved()).isEqualTo(0L);

        // 08:00 first AGENT use opens [08:00, 13:00) independently.
        clock.set("2026-10-15T08:00:00Z");
        var a1 = ((Accepted) usage.admit(request(owner, key()))).handle();
        usage.dispatch(a1);
        usage.complete(a1, () -> new AiCompletion<>("ok", writeAssistant(a1, conversation)));

        var agentWin = windows.findActiveWindow(owner, AiMeter.AGENT, clock.instant(), false).orElseThrow();
        assertThat(agentWin.start()).isEqualTo(Instant.parse("2026-10-15T08:00:00Z"));
        assertThat(agentWin.end()).isEqualTo(Instant.parse("2026-10-15T13:00:00Z"));
        assertThat(agentWin.used()).isEqualTo(1L);

        // 11:59:59 VISION use uses same window and does NOT extend window_end.
        clock.set("2026-10-15T11:59:59Z");
        var v2 = ((Accepted) usage.admit(visionRequest(farm, owner, cattle, key(), "edge"))).handle();
        usage.dispatch(v2);
        usage.complete(v2, () -> new AiCompletion<>("ok", writeVisionPreview(v2, cattle)));

        var visionWinSame = windows.findActiveWindow(owner, AiMeter.VISION, clock.instant(), false).orElseThrow();
        assertThat(visionWinSame.id()).isEqualTo(visionWin1.id());
        assertThat(visionWinSame.end()).isEqualTo(Instant.parse("2026-10-15T12:00:00Z"));
        assertThat(visionWinSame.used()).isEqualTo(2L);

        // 12:00:00 VISION window has expired, while AGENT window [08:00, 13:00) is still active.
        clock.set("2026-10-15T12:00:00Z");
        assertThat(windows.findActiveWindow(owner, AiMeter.VISION, clock.instant(), false)).isEmpty();
        assertThat(windows.findActiveWindow(owner, AiMeter.AGENT, clock.instant(), false)).isPresent();

        // 13:00:00 next VISION use opens a new lazy window [13:00, 18:00).
        clock.set("2026-10-15T13:00:00Z");
        var v3 = ((Accepted) usage.admit(visionRequest(farm, owner, cattle, key(), "next"))).handle();
        usage.dispatch(v3);
        usage.complete(v3, () -> new AiCompletion<>("ok", writeVisionPreview(v3, cattle)));

        var visionWin2 = windows.findActiveWindow(owner, AiMeter.VISION, clock.instant(), false).orElseThrow();
        assertThat(visionWin2.id()).isNotEqualTo(visionWin1.id());
        assertThat(visionWin2.start()).isEqualTo(Instant.parse("2026-10-15T13:00:00Z"));
        assertThat(visionWin2.end()).isEqualTo(Instant.parse("2026-10-15T18:00:00Z"));
        assertThat(visionWin2.used()).isEqualTo(1L);
    }

    @Test
    void t16_windowCrossesUtcMonthBoundaryWithoutResettingOrDoubleCharging() {
        clock.set("2026-10-31T23:00:00Z");
        setFixedV4Term(5, 2, 5, Instant.parse("2026-10-01T00:00:00Z"), Instant.parse("2026-12-01T00:00:00Z"));

        String octKey = key();
        assertThat(octKey).startsWith("2026-10:");
        var octReq = request(owner, octKey);
        var h1 = ((Accepted) usage.admit(octReq)).handle();
        usage.dispatch(h1);
        usage.complete(h1, () -> new AiCompletion<>("ok", writeAssistant(h1, conversation)));

        var winOct = windows.findActiveWindow(owner, AiMeter.AGENT, clock.instant(), false).orElseThrow();
        assertThat(winOct.start()).isEqualTo(Instant.parse("2026-10-31T23:00:00Z"));
        assertThat(winOct.end()).isEqualTo(Instant.parse("2026-11-01T04:00:00Z"));
        assertThat(winOct.used()).isEqualTo(1L);

        // Cross UTC month boundary to 2026-11-01T00:10:00Z: same window stays active!
        clock.set("2026-11-01T00:10:00Z");
        // Replaying the October request key returns Replay and does NOT double-charge.
        assertThat(usage.admit(octReq)).isInstanceOf(Replay.class);
        assertThat(windows.findActiveWindow(owner, AiMeter.AGENT, clock.instant(), false).orElseThrow().used())
                .isEqualTo(1L);

        // A new November key uses the 2nd (and final) slot in the SAME window.
        String novKey1 = key();
        assertThat(novKey1).startsWith("2026-11:");
        var h2 = ((Accepted) usage.admit(request(owner, novKey1))).handle();
        usage.dispatch(h2);
        usage.complete(h2, () -> new AiCompletion<>("ok", writeAssistant(h2, conversation)));

        var winAfter = windows.findActiveWindow(owner, AiMeter.AGENT, clock.instant(), false).orElseThrow();
        assertThat(winAfter.id()).isEqualTo(winOct.id());
        assertThat(winAfter.used()).isEqualTo(2L);

        // 3rd request at 01:00Z (still inside [23:00, 04:00)) is rejected!
        clock.set("2026-11-01T01:00:00Z");
        assertThatThrownBy(() -> usage.admit(request(owner, key())))
                .isInstanceOfSatisfying(AppException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.AI_USAGE_LIMIT_EXCEEDED));

        // At 04:00:00Z, window has expired and new window opens cleanly.
        clock.set("2026-11-01T04:00:00Z");
        var h3 = ((Accepted) usage.admit(request(owner, key()))).handle();
        assertThat(h3).isNotNull();
        var winNew = windows.findActiveWindow(owner, AiMeter.AGENT, clock.instant(), false).orElseThrow();
        assertThat(winNew.id()).isNotEqualTo(winOct.id());
        assertThat(winNew.reserved()).isEqualTo(1L);
    }

    @Test
    void t17_concurrentAdmissionsAcrossTwoFarmsRespectLastSingleSlot() throws Exception {
        clock.set("2026-10-15T10:00:00Z");
        setFixedV4Term(20, 1, 5, Instant.parse("2026-10-01T00:00:00Z"), Instant.parse("2026-11-01T00:00:00Z"));

        UUID farm2 = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Second owner farm')", farm2);
        addMember(farm2, owner, "FARM_OWNER");
        UUID conv2 = conversation(farm2, owner);

        int threads = 20;
        var ready = new CountDownLatch(threads);
        var start = new CountDownLatch(1);
        var accepted = new AtomicInteger();
        var exceeded = new AtomicInteger();
        var otherErrors = new AtomicInteger();

        try (var pool = Executors.newFixedThreadPool(threads)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                final UUID targetFarm = (i % 2 == 0) ? farm : farm2;
                final UUID targetConv = (i % 2 == 0) ? conversation : conv2;
                futures.add(pool.submit(() -> {
                    login(owner);
                    try {
                        ready.countDown();
                        assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                        var res = usage.admit(request(targetFarm, owner, AiOperationKind.AGENT_MESSAGE,
                                targetConv, "2026-10:" + UUID.randomUUID(), "concurrent-" + idx));
                        if (res instanceof Accepted) {
                            accepted.incrementAndGet();
                        }
                    } catch (AppException e) {
                        if (e.getErrorCode() == ErrorCode.AI_USAGE_LIMIT_EXCEEDED) {
                            exceeded.incrementAndGet();
                        } else {
                            otherErrors.incrementAndGet();
                        }
                    } catch (Exception e) {
                        otherErrors.incrementAndGet();
                    } finally {
                        org.springframework.security.core.context.SecurityContextHolder.clearContext();
                    }
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (var f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        }
        login(owner);

        assertThat(otherErrors.get()).isZero();
        assertThat(accepted.get()).isEqualTo(1);
        assertThat(exceeded.get()).isEqualTo(threads - 1);

        var win = windows.findActiveWindow(owner, AiMeter.AGENT, clock.instant(), false).orElseThrow();
        assertThat(win.used()).isEqualTo(0L);
        assertThat(win.reserved()).isEqualTo(1L);
    }

    @Test
    void t19_failedFirstAttemptDropsEmptyWindow_expiryNeverRefundsNewWindow_and90DayPurgePreservesAudit() {
        clock.set("2026-10-15T07:00:00Z");
        setFixedV4Term(20, 5, 5, Instant.parse("2026-10-01T00:00:00Z"), Instant.parse("2026-11-01T00:00:00Z"));

        // 1. First attempt fails before completion -> window is dropped completely!
        var first = ((Accepted) usage.admit(request(owner, key()))).handle();
        assertThat(windows.findActiveWindow(owner, AiMeter.AGENT, clock.instant(), false)).isPresent();
        usage.fail(first, AiFailureEvidence.NO_DISPATCH, ErrorCode.SERVICE_UNAVAILABLE);
        assertThat(windows.findActiveWindow(owner, AiMeter.AGENT, clock.instant(), false)).isEmpty();
        var firstAlloc = windows.findAllocation(first.operationId()).orElseThrow();
        assertThat(firstAlloc.state()).isEqualTo("RELEASED");
        assertThat(firstAlloc.windowId()).isNull();

        // 2. Open window W1 at 08:00, commit 1 op and leave 1 op dispatched/uncompleted across window expiry.
        clock.set("2026-10-15T08:00:00Z");
        var opKeep = ((Accepted) usage.admit(request(owner, key()))).handle();
        usage.dispatch(opKeep);
        usage.complete(opKeep, () -> new AiCompletion<>("ok", writeAssistant(opKeep, conversation)));
        UUID w1Id = windows.findActiveWindow(owner, AiMeter.AGENT, clock.instant(), false).orElseThrow().id();

        clock.set("2026-10-15T12:55:00Z");
        var opTimedOut = ((Accepted) usage.admit(request(owner, key()))).handle();
        usage.dispatch(opTimedOut);
        // W1 now has used=1, reserved=1.

        // Advance past W1 end (13:00) AND past opTimedOut deadline (13:10) -> open W2 at 13:15 with 1 succeeded op.
        clock.set("2026-10-15T13:15:00Z");
        var opW2 = ((Accepted) usage.admit(request(owner, key()))).handle();
        usage.dispatch(opW2);
        usage.complete(opW2, () -> new AiCompletion<>("ok", writeAssistant(opW2, conversation)));
        var w2Before = windows.findActiveWindow(owner, AiMeter.AGENT, clock.instant(), false).orElseThrow();
        assertThat(w2Before.id()).isNotEqualTo(w1Id);
        assertThat(w2Before.used()).isEqualTo(1L);
        assertThat(w2Before.reserved()).isEqualTo(0L);

        // Run recovery: opTimedOut expires and releases ONLY on W1, NEVER touching W2!
        assertThat(recovery.reconcile(clock.instant(), 100)).isEqualTo(1);
        assertThat(state(opTimedOut)).isEqualTo("ABANDONED");
        long w1Reserved = jdbc.queryForObject("SELECT reserved FROM owner_ai_quota_windows WHERE id = ?", Long.class, w1Id);
        long w1Used = jdbc.queryForObject("SELECT used FROM owner_ai_quota_windows WHERE id = ?", Long.class, w1Id);
        assertThat(w1Reserved).isZero();
        assertThat(w1Used).isEqualTo(1L);
        var w2After = windows.findActiveWindow(owner, AiMeter.AGENT, clock.instant(), false).orElseThrow();
        assertThat(w2After.used()).isEqualTo(1L);
        assertThat(w2After.reserved()).isEqualTo(0L);

        // 3. High 03: 90-day tombstone purge deletes farm_ai_operations cleanly without FK failure!
        clock.set("2027-02-05T00:00:00Z");
        int purged = recovery.purgeTombstones(clock.instant(), 100);
        assertThat(purged).isGreaterThanOrEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_ai_operations WHERE id = ?", Long.class, first.operationId()))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_ai_operations WHERE id = ?", Long.class, opTimedOut.operationId()))
                .isZero();
        // Allocation audit rows survive with recorded_operation_id intact and operation_id set to NULL!
        UUID opIdNullable = jdbc.queryForObject(
                "SELECT operation_id FROM owner_ai_operation_allocations WHERE recorded_operation_id = ?",
                UUID.class, opTimedOut.operationId());
        assertThat(opIdNullable).isNull();
        assertThat(windows.findAllocation(opTimedOut.operationId())).isPresent();
    }

    @Test
    void t20_visionPreviewAndIntakeScanShareSameOwnerVisionWindow() {
        clock.set("2026-10-15T09:00:00Z");
        setFixedV4Term(2, 10, 5, Instant.parse("2026-10-01T00:00:00Z"), Instant.parse("2026-11-01T00:00:00Z"));

        UUID cattle = insertCattle(farm);
        var v1 = ((Accepted) usage.admit(visionRequest(farm, owner, cattle, key(), "preview"))).handle();
        usage.dispatch(v1);
        usage.complete(v1, () -> new AiCompletion<>("ok", writeVisionPreview(v1, cattle)));

        UUID intakeLine = insertIntakeLine(farm);
        AiRequest intakeReq = new AiRequest(
                farm, owner, AiOperationKind.INTAKE_SCAN, intakeLine, key(),
                AiRequestFingerprint.intakeScan(intakeLine, "b".repeat(64), "image/jpeg"));
        var v2 = ((Accepted) usage.admit(intakeReq)).handle();
        usage.dispatch(v2);
        usage.complete(v2, () -> new AiCompletion<>("ok", writeIntakeScan(farm, intakeLine)));

        var win = windows.findActiveWindow(owner, AiMeter.VISION, clock.instant(), false).orElseThrow();
        assertThat(win.used()).isEqualTo(2L);

        // 3rd VISION call (either VISION_PREVIEW or INTAKE_SCAN) hits shared limit!
        assertThatThrownBy(() -> usage.admit(visionRequest(farm, owner, cattle, key(), "third")))
                .isInstanceOfSatisfying(AppException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.AI_USAGE_LIMIT_EXCEEDED));
    }

    @Test
    void t22_midWindowPlanChangeAdjustsRemainingWithoutResettingWindowAndAlertsDoNotSpam() {
        clock.set("2026-10-15T09:00:00Z");
        setFixedV4Term(20, 5, 5, Instant.parse("2026-10-01T00:00:00Z"), Instant.parse("2026-11-01T00:00:00Z"));

        // Use 4 out of 5 -> remaining = 1 (20% threshold crossed!).
        for (int i = 0; i < 4; i++) {
            var h = ((Accepted) usage.admit(request(owner, key()))).handle();
            usage.dispatch(h);
            usage.complete(h, () -> new AiCompletion<>("ok", writeAssistant(h, conversation)));
        }
        var win1 = windows.findActiveWindow(owner, AiMeter.AGENT, clock.instant(), false).orElseThrow();
        assertThat(win1.used()).isEqualTo(4L);
        assertThat(alertThresholds(win1.id())).containsExactly(20);

        // Use 5th -> remaining = 0 (10% and 0% crossed; 20% NOT duplicated!).
        var h5 = ((Accepted) usage.admit(request(owner, key()))).handle();
        usage.dispatch(h5);
        usage.complete(h5, () -> new AiCompletion<>("ok", writeAssistant(h5, conversation)));
        assertThat(alertThresholds(win1.id())).containsExactlyInAnyOrder(20, 10, 0);

        // Mid-window upgrade to limit=10: same window, used stays 5, window_end unchanged, 6th request succeeds!
        setFixedV4Term(20, 10, 5, Instant.parse("2026-10-01T00:00:00Z"), Instant.parse("2026-11-01T00:00:00Z"));
        var h6 = ((Accepted) usage.admit(request(owner, key()))).handle();
        usage.dispatch(h6);
        usage.complete(h6, () -> new AiCompletion<>("ok", writeAssistant(h6, conversation)));
        var winUpgraded = windows.findActiveWindow(owner, AiMeter.AGENT, clock.instant(), false).orElseThrow();
        assertThat(winUpgraded.id()).isEqualTo(win1.id());
        assertThat(winUpgraded.end()).isEqualTo(win1.end());
        assertThat(winUpgraded.used()).isEqualTo(6L);

        // Mid-window downgrade to limit=3 (< used=6): remaining clamped to 0, never negative, blocks further calls.
        setFixedV4Term(20, 3, 5, Instant.parse("2026-10-01T00:00:00Z"), Instant.parse("2026-11-01T00:00:00Z"));
        assertThatThrownBy(() -> usage.admit(request(owner, key())))
                .isInstanceOfSatisfying(AppException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.AI_USAGE_LIMIT_EXCEEDED));
    }

    @Test
    void t24_rolloutModesObserveAndOffAllowWithoutAccumulatingDebt() {
        clock.set("2026-10-15T10:00:00Z");
        setFixedV4Term(20, 1, 5, Instant.parse("2026-10-01T00:00:00Z"), Instant.parse("2026-11-01T00:00:00Z"));

        AiUsageService observe = service(EnforcementMode.OBSERVE);
        var h1 = ((Accepted) observe.admit(request(owner, key()))).handle();
        observe.dispatch(h1);
        observe.complete(h1, () -> new AiCompletion<>("ok", writeAssistant(h1, conversation)));

        // 2nd call in OBSERVE mode is allowed, increments would_deny, and does NOT push used > limit (no debt).
        var h2 = ((Accepted) observe.admit(request(owner, key()))).handle();
        observe.dispatch(h2);
        observe.complete(h2, () -> new AiCompletion<>("ok", writeAssistant(h2, conversation)));
        assertThat(metrics.get("smartcattle.ai.usage.would_deny").tag("reason", "AI_USAGE_LIMIT_EXCEEDED")
                .tag("meter", "AGENT").counter().count()).isEqualTo(1.0);
        var win = windows.findActiveWindow(owner, AiMeter.AGENT, clock.instant(), false).orElseThrow();
        assertThat(win.used()).isEqualTo(1L);

        // OFF mode also allows without error or debt.
        AiUsageService off = service(EnforcementMode.OFF);
        assertThat(off.admit(request(owner, key()))).isInstanceOf(Accepted.class);

        // Switching to ENFORCE immediately blocks.
        AiUsageService enforce = service(EnforcementMode.ENFORCE);
        assertThatThrownBy(() -> enforce.admit(request(owner, key())))
                .isInstanceOfSatisfying(AppException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.AI_USAGE_LIMIT_EXCEEDED));
    }

    private UUID insertCattle(UUID farmId) {
        UUID cattle = UUID.randomUUID();
        new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())).executeWithoutResult(status -> {
            jdbc.update("INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date) VALUES (?,?,?,'Brahman','MALE','2024-01-01')",
                    cattle, farmId, "win-" + cattle);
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

    private UUID insertIntakeLine(UUID farmId) {
        UUID orderId = UUID.randomUUID();
        UUID lineId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO intake_orders(id, farm_id, work_task_id, breed, price_per_head, created_by)
                VALUES (?, ?, ?, 'Brahman', 15000000, ?)
                """, orderId, farmId, UUID.randomUUID(), owner);
        jdbc.update("""
                INSERT INTO intake_order_lines(id, farm_id, order_id, position, ear_tag_code)
                VALUES (?, ?, ?, 0, ?)
                """, lineId, farmId, orderId, "TAG-" + lineId.toString().substring(0, 8));
        return lineId;
    }

    private AiResultRef writeIntakeScan(UUID farmId, UUID lineId) {
        UUID scanId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO intake_line_scans(id, farm_id, line_id, object_key, media_type, predicted_label,
                    confidence, model_version, needs_review, taken_at, taken_by)
                VALUES (?, ?, ?, ?, 'image/jpeg', 'HEALTHY', 91.50, 'test-v1', false, ?, ?)
                """, scanId, farmId, lineId, "farms/" + farmId + "/intake/" + scanId + ".jpg",
                Timestamp.from(clock.instant()), owner);
        return new AiResultRef(AiOperationKind.INTAKE_SCAN, scanId, null, null, null);
    }

    private List<Integer> alertThresholds(UUID windowId) {
        return jdbc.queryForList(
                "SELECT threshold_pct FROM owner_ai_quota_alert_receipts WHERE window_id = ? ORDER BY threshold_pct DESC",
                Integer.class, windowId);
    }
}
