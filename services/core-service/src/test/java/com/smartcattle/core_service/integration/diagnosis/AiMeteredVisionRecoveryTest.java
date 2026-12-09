package com.smartcattle.core_service.integration.diagnosis;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.testsupport.ai.AiUsageTestDatabase;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.diagnosis.cleanup.DiagnosisImageCleanupRepository;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisDtos.PreviewResponse;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisPersistenceService;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisPersistenceQueryRepository;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisPreview;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisPreviewRepository;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisRecordRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementResolver;
import com.smartcattle.core_service.domain.subscription.entitlement.FarmOwnerLookup;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionPolicyProperties;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EnforcementMode;
import com.smartcattle.core_service.domain.subscription.usage.AiAdmissionHandle;
import com.smartcattle.core_service.domain.subscription.usage.AiQuotaResolver;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Accepted;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Replay;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageProperties;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageRepository;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.VisionResult;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real SQL and commit faults; no external Vision or R2 request. */
class AiMeteredVisionRecoveryTest extends AiUsageTestDatabase {
    private DiagnosisPreviewRepository previews;
    private DiagnosisPersistenceService persistence;
    private UUID cattle;
    private static final VisionResult RESULT = new VisionResult(VisionResult.Label.LSD, 87.5,
            "test-only", "LSD", "Preliminary image label", false, 12.5, "Not a clinical diagnosis");

    @BeforeEach void visionBoundary() {
        cattle = newCattle();
        previews = new DiagnosisPreviewRepository(jdbc, new ObjectMapper().findAndRegisterModules());
        persistence = persistence(usage);
    }

    @Test void readyAndQuotaCommitTogether() {
        String key = key();
        var request = request(farm, owner, AiOperationKind.VISION_PREVIEW, cattle, key, "note");
        var handle = ((Accepted) usage.admit(request)).handle();
        assertThat(usage.dispatch(handle)).isTrue();
        upload(handle, cattle, owner);
        var result = finish(handle);
        assertThat(result.id()).isEqualTo(handle.operationId());
        assertThat(result.result()).isEqualTo(RESULT);
        assertThat(result.canSave()).isTrue();
        assertThat(stored(handle).storageReady()).isTrue();
        assertThat(state(handle)).isEqualTo("SUCCEEDED");
        assertThat(visionCounter("used")).isEqualTo(1);
        assertThat(visionCounter("reserved")).isZero();
        assertThat(((Replay) usage.admit(request)).result().resourceId()).isEqualTo(result.id());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM diagnosis_records WHERE farm_id=?", Long.class, farm)).isZero();
    }

    @Test void readyTransitionRollsBackWhenCounterWriteFails() {
        var handle = dispatched(); upload(handle, cattle, owner);
        jdbc.execute("CREATE FUNCTION owned_vision_counter_failure() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
                + "IF NEW.farm_id='" + farm + "'::uuid AND NEW.used>OLD.used THEN RAISE EXCEPTION 'synthetic failure'; END IF; RETURN NEW; END $$");
        jdbc.execute("CREATE TRIGGER owned_vision_counter_failure BEFORE UPDATE ON farm_ai_usage_buckets FOR EACH ROW EXECUTE FUNCTION owned_vision_counter_failure()");
        try {
            assertThatThrownBy(() -> finish(handle)).isInstanceOfSatisfying(AppException.class,
                    e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
            unchanged(handle);
        } finally {
            jdbc.execute("DROP TRIGGER owned_vision_counter_failure ON farm_ai_usage_buckets");
            jdbc.execute("DROP FUNCTION owned_vision_counter_failure()");
        }
    }

    @Test void lateUploadCannotFinalizeExpiredWork() {
        var handle = dispatched(); upload(handle, cattle, owner);
        clock.set("2026-10-15T12:15:00Z");
        assertThatThrownBy(() -> finish(handle)).isInstanceOfSatisfying(AppException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.AI_REQUEST_EXPIRED));
        unchanged(handle);
    }

    @Test void cleanupClaimPreventsLateReadyMutation() {
        var handle = dispatched(); upload(handle, cattle, owner);
        clock.set("2026-10-15T12:05:00Z");
        var task = previews.findDueForCleanup(clock.instant(), 100).stream()
                .filter(candidate -> candidate.previewId().equals(handle.operationId())).findFirst().orElseThrow();
        assertThat(previews.claimCleanup(task, clock.instant(), clock.instant().plusSeconds(60))).isTrue();
        assertThatThrownBy(() -> finish(handle)).isInstanceOf(AppException.class);
        assertThat(stored(handle).storageState()).isEqualTo(DiagnosisPreview.StorageState.CLEANUP_PENDING);
        assertThat(state(handle)).isEqualTo("DISPATCHED");
        assertThat(visionCounter("used")).isZero();
        assertThat(visionCounter("reserved")).isEqualTo(1);
    }

    @Test void staleCallerTimestampCannotExtendTheUploadLease() {
        var handle = dispatched(); upload(handle, cattle, owner);
        var oldCallerTime = clock.instant();
        clock.set("2026-10-15T12:05:00Z");
        assertThatThrownBy(() -> persistence.finalizeMeteredPreview(handle, handle.operationId(), oldCallerTime))
                .isInstanceOf(AppException.class);
        unchanged(handle);
    }

    @Test void anOperationCannotFinalizeAnotherUploadIntent() {
        var handle = dispatched(); upload(handle, cattle, owner);
        assertThatThrownBy(() -> persistence.finalizeMeteredPreview(handle, UUID.randomUUID(), clock.instant()))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        unchanged(handle);
    }

    @Test void terminalOperationCannotMakeAnUploadedObjectUsable() {
        var handle = dispatched(); upload(handle, cattle, owner);
        usage.fail(handle, AiFailureEvidence.COMPLETE_NO_RESULT, ErrorCode.AI_REQUEST_EXPIRED);
        // Simulate the terminal scheduler state without claiming the Task 6 worker exists yet.
        jdbc.update("UPDATE farm_ai_operations SET state='ABANDONED' WHERE id=?", handle.operationId());
        assertThatThrownBy(() -> finish(handle)).isInstanceOf(AppException.class);
        assertThat(state(handle)).isEqualTo("ABANDONED");
        assertThat(stored(handle).storageReady()).isFalse();
        assertThat(visionCounter("used")).isZero(); assertThat(visionCounter("reserved")).isZero();
    }

    @Test void cattleExitDuringUploadCannotFinalize() {
        var handle = dispatched(); upload(handle, cattle, owner);
        jdbc.update("UPDATE cattle SET status='EXITED' WHERE farm_id=? AND id=?", farm, cattle);
        assertThatThrownBy(() -> finish(handle)).isInstanceOfSatisfying(AppException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        unchanged(handle);
    }

    @Test void actorRevocationDuringUploadCannotFinalize() {
        var handle = dispatched(); upload(handle, cattle, owner);
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?", farm, owner);
        assertThatThrownBy(() -> finish(handle)).isInstanceOfSatisfying(AppException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        unchanged(handle);
    }

    @Test void previewFromAnotherActorCannotBecomeReady() {
        var handle = dispatched(); upload(handle, cattle, worker);
        assertThatThrownBy(() -> finish(handle)).isInstanceOf(AppException.class);
        assertThat(previews.find(farm, worker, handle.operationId()).orElseThrow().storageReady()).isFalse();
        assertThat(visionCounter("used")).isZero();
        assertThat(visionCounter("reserved")).isEqualTo(1);
    }

    @Test void wrongAnimalRollsBackReadyBeforeCharging() {
        var handle = dispatched(); upload(handle, newCattle(), owner);
        assertThatThrownBy(() -> finish(handle)).isInstanceOf(AppException.class);
        unchanged(handle);
    }

    @Test void successfulReadyCannotCompleteTwice() {
        var handle = dispatched(); upload(handle, cattle, owner); finish(handle);
        assertThatThrownBy(() -> finish(handle)).isInstanceOf(AppException.class);
        assertThat(state(handle)).isEqualTo("SUCCEEDED");
        assertThat(visionCounter("used")).isEqualTo(1);
        assertThat(visionCounter("reserved")).isZero();
    }

    @Test void cleanupIntentCannotInvalidateAcceptedReadyObject() {
        var handle = dispatched(); upload(handle, cattle, owner); finish(handle);
        assertThat(previews.markCleanupPending(farm, owner, handle.operationId(), clock.instant())).isFalse();
        assertThat(stored(handle).storageReady()).isTrue();
        assertThat(state(handle)).isEqualTo("SUCCEEDED");
        assertThat(previews.findDueForCleanup(clock.instant(), 100))
                .noneMatch(task -> task.previewId().equals(handle.operationId()));
    }

    @Test void uncertainOperationCanReconcileReadyWithoutAnotherInference() {
        var handle = dispatched(); upload(handle, cattle, owner);
        usage.fail(handle, AiFailureEvidence.UNKNOWN, ErrorCode.SERVICE_UNAVAILABLE);
        assertThat(state(handle)).isEqualTo("UNCERTAIN");
        finish(handle);
        assertThat(state(handle)).isEqualTo("SUCCEEDED");
        assertThat(visionCounter("used")).isEqualTo(1);
        assertThat(visionCounter("reserved")).isZero();
    }

    @Test void lostCommitAcknowledgementPreservesAcceptedReadyObject() {
        var commits = new AmbiguousCommitManager(new DataSourceTransactionManager(jdbc.getDataSource()));
        var codec = new EntitlementPolicyCodec();
        usage = new AiUsageService(new AiUsageRepository(jdbc, codec), new AiQuotaResolver(new EntitlementResolver(jdbc, new FarmOwnerLookup(jdbc), new OwnerPlanTermRepository(jdbc, codec))),
                new SubscriptionPolicyProperties(EnforcementMode.ENFORCE),
                new AiUsageProperties(Duration.ofMinutes(15), Duration.ofMinutes(1), 100, 10), clock, metrics, commits, membershipSessions());
        persistence = persistence(usage);
        String key = key(); var request = request(farm, owner, AiOperationKind.VISION_PREVIEW, cattle, key, "note");
        var handle = ((Accepted) usage.admit(request)).handle(); usage.dispatch(handle); upload(handle, cattle, owner);
        commits.loseNext.set(true);
        assertThatThrownBy(() -> finish(handle)).isInstanceOfSatisfying(AppException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
        assertThat(state(handle)).isEqualTo("SUCCEEDED");
        assertThat(stored(handle).storageReady()).isTrue();
        assertThat(usage.admit(request)).isInstanceOf(Replay.class);
        assertThat(previews.findDueForCleanup(clock.instant(), 100)).noneMatch(task -> task.previewId().equals(handle.operationId()));
        assertThat(visionCounter("used")).isEqualTo(1); assertThat(visionCounter("reserved")).isZero();
    }

    @Test void concurrentCompletionChargesOneReadyPreview() throws Exception {
        var handle = dispatched(); upload(handle, cattle, owner);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> completeAttempt(handle));
            var second = executor.submit(() -> completeAttempt(handle));
            assertThat(List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(stored(handle).storageReady()).isTrue();
        assertThat(visionCounter("used")).isEqualTo(1); assertThat(visionCounter("reserved")).isZero();
    }

    @Test void cleanupRacingLateFinalizationCannotMakeTheImageUsable() throws Exception {
        var handle = dispatched(); upload(handle, cattle, owner);
        clock.set("2026-10-15T12:05:00Z");
        var task = previews.findDueForCleanup(clock.instant(), 100).stream()
                .filter(candidate -> candidate.previewId().equals(handle.operationId())).findFirst().orElseThrow();
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var cleanup = executor.submit(() -> {
                assertThat(start.await(20, TimeUnit.SECONDS)).isTrue();
                return previews.claimCleanup(task, clock.instant(), clock.instant().plusSeconds(60));
            });
            var ready = executor.submit(() -> {
                assertThat(start.await(20, TimeUnit.SECONDS)).isTrue();
                return completeAttempt(handle);
            });
            start.countDown();
            assertThat(cleanup.get(20, TimeUnit.SECONDS)).isTrue();
            assertThat(ready.get(20, TimeUnit.SECONDS)).isFalse();
        }
        assertThat(stored(handle).storageState()).isEqualTo(DiagnosisPreview.StorageState.CLEANUP_PENDING);
        assertThat(state(handle)).isEqualTo("DISPATCHED");
        assertThat(visionCounter("used")).isZero(); assertThat(visionCounter("reserved")).isEqualTo(1);
    }

    @Test void readyWriterRechecksUploadLeaseAfterAnActualSqlLockWait() throws Exception {
        var handle = dispatched(); upload(handle, cattle, owner);
        var callerTime = clock.instant();
        CountDownLatch locked = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicInteger blocker = new AtomicInteger();
        try (var executor = Executors.newFixedThreadPool(2)) {
            var holder = executor.submit(() -> new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()))
                    .executeWithoutResult(tx -> {
                        blocker.set(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                        previews.findForUpdate(farm, owner, handle.operationId()).orElseThrow();
                        locked.countDown();
                        try { assertThat(release.await(20, TimeUnit.SECONDS)).isTrue(); }
                        catch (InterruptedException error) {
                            Thread.currentThread().interrupt(); throw new AssertionError("Interrupted owned lock", error);
                        }
                    }));
            try {
                assertThat(locked.await(20, TimeUnit.SECONDS)).isTrue();
                var writer = executor.submit(() -> {
                    login(owner);
                    try { persistence.finalizeMeteredPreview(handle, handle.operationId(), callerTime); return true; }
                    catch (AppException error) {
                        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.CONFLICT); return false;
                    } finally { SecurityContextHolder.clearContext(); }
                });
                awaitOwnedSqlWait(blocker.get());
                clock.set("2026-10-15T12:05:00Z");
                release.countDown();
                holder.get(20, TimeUnit.SECONDS);
                assertThat(writer.get(20, TimeUnit.SECONDS)).isFalse();
            } finally { release.countDown(); }
        }
        unchanged(handle);
    }

    private void awaitOwnedSqlWait(int blocker) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            if (Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, "SELECT EXISTS (SELECT 1 FROM pg_stat_activity "
                    + "WHERE datname=current_database() AND ?=ANY(pg_blocking_pids(pid)))", Boolean.class, blocker))) return;
            Thread.sleep(20);
        }
        throw new AssertionError("Owned READY writer did not reach the SQL lock");
    }

    private boolean completeAttempt(AiAdmissionHandle handle) {
        login(owner);
        try { finish(handle); return true; }
        catch (AppException e) { assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONFLICT); return false; }
        finally { SecurityContextHolder.clearContext(); }
    }

    private DiagnosisPersistenceService persistence(AiUsageService service) {
        return new DiagnosisPersistenceService(new DiagnosisPersistenceQueryRepository(jdbc), previews, new DiagnosisRecordRepository(jdbc),
                new DiagnosisImageCleanupRepository(jdbc), service, clock, membershipSessions());
    }
    private AiAdmissionHandle dispatched() {
        var handle = ((Accepted) usage.admit(request(farm, owner, AiOperationKind.VISION_PREVIEW, cattle, key(), "note"))).handle();
        assertThat(usage.dispatch(handle)).isTrue(); return handle;
    }
    private void upload(AiAdmissionHandle handle, UUID target, UUID actor) {
        String object = "farms/" + farm + "/diagnosis-previews/" + handle.operationId() + "/" + "a".repeat(64) + ".jpg";
        previews.insert(DiagnosisPreview.createUploadingWithKey(handle.operationId(), farm, target, actor, RESULT,
                "a".repeat(64), "image/jpeg", object, "note", clock.instant(), Duration.ofMinutes(15), Duration.ofMinutes(5)));
    }
    private PreviewResponse finish(AiAdmissionHandle handle) {
        return persistence.finalizeMeteredPreview(handle, handle.operationId(), clock.instant());
    }
    private DiagnosisPreview stored(AiAdmissionHandle handle) { return previews.find(farm, owner, handle.operationId()).orElseThrow(); }
    private void unchanged(AiAdmissionHandle handle) {
        assertThat(stored(handle).storageState()).isEqualTo(DiagnosisPreview.StorageState.UPLOADING);
        assertThat(state(handle)).isEqualTo("DISPATCHED");
        assertThat(visionCounter("used")).isZero(); assertThat(visionCounter("reserved")).isEqualTo(1);
    }
    private long visionCounter(String column) {
        assertThat(column).isIn("used", "reserved");
        return jdbc.queryForObject("SELECT coalesce(sum(" + column + "),0) FROM farm_ai_usage_buckets WHERE farm_id=? AND meter='VISION'", Long.class, farm);
    }
    private UUID newCattle() {
        UUID id = UUID.randomUUID();
        new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())).executeWithoutResult(tx -> {
            jdbc.update("INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date) VALUES (?,?,?,'Brahman','MALE','2024-01-01')", id, farm, "vision-" + id);
            jdbc.update("INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,initial_weight_kg,initial_health_status,created_by) "
                    + "VALUES (?,?,?,'Purchased','2026-01-01',1000,200,'HEALTHY',?)", UUID.randomUUID(), farm, id, owner);
        });
        return id;
    }

    private static final class AmbiguousCommitManager implements PlatformTransactionManager {
        private final PlatformTransactionManager delegate;
        final AtomicBoolean loseNext = new AtomicBoolean();
        AmbiguousCommitManager(PlatformTransactionManager delegate) { this.delegate = delegate; }
        @Override public TransactionStatus getTransaction(TransactionDefinition definition) { return delegate.getTransaction(definition); }
        @Override public void commit(TransactionStatus status) {
            delegate.commit(status);
            if (loseNext.compareAndSet(true, false)) throw new TransactionSystemException("Synthetic lost acknowledgement");
        }
        @Override public void rollback(TransactionStatus status) { delegate.rollback(status); }
    }
}
