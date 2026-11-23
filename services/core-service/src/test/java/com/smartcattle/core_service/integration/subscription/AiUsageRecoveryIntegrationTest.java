package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.ai.AiUsageTestDatabase;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisPreview;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisPreviewRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.usage.AiAdmissionHandle;
import com.smartcattle.core_service.domain.subscription.usage.AiResultEvidenceReader;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Accepted;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiCompletion;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Replay;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageProperties;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageRecoveryService;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageRecoveryScheduler;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageRepository;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.VisionResult;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Committed isolated SQL; recovery has no provider/storage dependency or principal requirement. */
class AiUsageRecoveryIntegrationTest extends AiUsageTestDatabase {
    private AiUsageRecoveryService recovery;

    @BeforeEach void recoveryBoundary() { recovery = recoverer(); }

    @AfterEach void removeOwnedLedgerFixture() {
        // Global recovery sees the whole owned schema; no earlier test's live row may bleed into a later clock.
        jdbc.update("DELETE FROM farm_ai_operations WHERE farm_id=?", farm);
        jdbc.update("DELETE FROM farm_ai_usage_buckets WHERE farm_id=?", farm);
    }

    private AiUsageRecoveryService recoverer() {
        return new AiUsageRecoveryService(new AiUsageRepository(jdbc, new EntitlementPolicyCodec()),
                new AiResultEvidenceReader(jdbc), new AiUsageProperties(Duration.ofMinutes(15), Duration.ofMinutes(1), 100, 10),
                clock, metrics, new DataSourceTransactionManager(jdbc.getDataSource()));
    }

    @Test void undispatchedReservationExpiresOnce() {
        var handle = accepted(); expired();
        assertThat(recovery.reconcile(clock.instant(), 100)).isEqualTo(1);
        assertThat(recovery.reconcile(clock.instant(), 100)).isZero();
        assertThat(state(handle)).isEqualTo("FAILED");
        assertThat(counter("reserved")).isZero(); assertThat(counter("used")).isZero();
        assertThat(jdbc.queryForObject("SELECT dispatched_at IS NULL FROM farm_ai_operations WHERE id=?", Boolean.class, handle.operationId())).isTrue();
    }

    @Test void unknownOutcomeRetainsUntilDeadline() {
        var handle = dispatched(); usage.fail(handle, AiFailureEvidence.UNKNOWN, ErrorCode.SERVICE_UNAVAILABLE);
        clock.set("2026-10-15T12:14:59Z");
        assertThat(recovery.reconcile(clock.instant(), 100)).isZero();
        assertThat(state(handle)).isEqualTo("UNCERTAIN"); assertThat(counter("reserved")).isEqualTo(1);
        expired(); assertThat(recovery.reconcile(clock.instant(), 100)).isEqualTo(1);
        assertThat(state(handle)).isEqualTo("ABANDONED"); assertThat(counter("reserved")).isZero();
        assertThat(usage.dispatch(handle)).isFalse();
    }

    @Test void lateWriterCannotChangeAbandonedState() {
        var handle = dispatched(); expired(); recovery.reconcile(clock.instant(), 100);
        assertThatThrownBy(() -> usage.complete(handle, () -> new AiCompletion<>("late", writeAssistant(handle, conversation))))
                .isInstanceOf(AppException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE farm_id=?", Long.class, farm)).isZero();
        assertThat(state(handle)).isEqualTo("ABANDONED"); assertThat(counter("used")).isZero();
    }

    @Test void twoRecoverersReleaseOnce() throws Exception {
        var handle = dispatched(); expired(); var second = recoverer();
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> { assertThat(start.await(10, TimeUnit.SECONDS)).isTrue(); return recovery.reconcile(clock.instant(), 100); });
            var b = pool.submit(() -> { assertThat(start.await(10, TimeUnit.SECONDS)).isTrue(); return second.reconcile(clock.instant(), 100); });
            start.countDown();
            assertThat(a.get(20, TimeUnit.SECONDS) + b.get(20, TimeUnit.SECONDS)).isEqualTo(1);
        } finally { start.countDown(); }
        assertThat(state(handle)).isEqualTo("ABANDONED"); assertThat(counter("reserved")).isZero();
    }

    @Test void boundedScanMakesProgressAcrossDueWork() {
        policy(5, 5); var a = dispatched(); var b = dispatched(); var c = dispatched(); expired();
        assertThat(recovery.reconcile(clock.instant(), 2)).isEqualTo(2);
        assertThat(counter("reserved")).isEqualTo(1);
        assertThat(recovery.reconcile(clock.instant(), 2)).isEqualTo(1);
        assertThat(state(a)).isEqualTo("ABANDONED"); assertThat(state(b)).isEqualTo("ABANDONED"); assertThat(state(c)).isEqualTo("ABANDONED");
    }

    @Test void recoveryReleasesEvenAfterMembershipRevocation() {
        var handle = dispatched(); jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?", farm, owner);
        expired(); assertThat(recovery.reconcile(clock.instant(), 100)).isEqualTo(1);
        assertThat(counter("reserved")).isZero(); assertThat(state(handle)).isEqualTo("ABANDONED");
    }

    @Test void validAtomicSuccessIsNotChargedAgainByRecovery() {
        var request = request(owner, key()); var handle = ((Accepted) usage.admit(request)).handle(); usage.dispatch(handle);
        usage.complete(handle, () -> new AiCompletion<>("safe", writeAssistant(handle, conversation)));
        expired(); assertThat(recovery.reconcile(clock.instant(), 100)).isZero();
        assertThat(usage.admit(request)).isInstanceOf(Replay.class);
        assertThat(counter("used")).isEqualTo(1); assertThat(counter("reserved")).isZero();
    }

    @Test void unrelatedAssistantCannotBeInventedAsResultEvidence() {
        var handle = dispatched(); writeAssistant(handle, conversation); expired();
        assertThat(recovery.reconcile(clock.instant(), 100)).isEqualTo(1);
        assertThat(state(handle)).isEqualTo("ABANDONED"); assertThat(counter("used")).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE farm_id=?", Long.class, farm)).isEqualTo(1);
    }

    @Test void durableResultReconcilesWithoutProvider() {
        var handle = visionReady(owner); // Intentional interrupted legacy boundary: READY before accounting.
        assertThat(recovery.reconcile(clock.instant(), 100)).isEqualTo(1);
        assertThat(recovery.reconcile(clock.instant(), 100)).isZero();
        assertThat(state(handle)).isEqualTo("SUCCEEDED");
        assertThat(visionCounter("used")).isEqualTo(1); assertThat(visionCounter("reserved")).isZero();
    }

    @Test void evidenceCheckedFirstAtDeadline() {
        var handle = visionReady(owner); expired();
        assertThat(recovery.reconcile(clock.instant(), 100)).isEqualTo(1);
        assertThat(state(handle)).isEqualTo("SUCCEEDED"); assertThat(visionCounter("used")).isEqualTo(1);
    }

    @Test void wrongActorReadyPreviewIsNotEvidence() {
        var handle = visionReady(worker); expired(); recovery.reconcile(clock.instant(), 100);
        assertThat(state(handle)).isEqualTo("ABANDONED"); assertThat(visionCounter("used")).isZero();
    }

    @Test void expiredUnsavedReadyPreviewIsNotUsableEvidence() {
        var handle = visionReady(owner); clock.set("2026-10-15T13:00:00Z"); recovery.reconcile(clock.instant(), 100);
        assertThat(state(handle)).isEqualTo("ABANDONED"); assertThat(visionCounter("used")).isZero();
    }

    @Test void counterWriteFaultRollsBackRecoveryAndNextScanRetries() {
        var handle = dispatched(); expired();
        jdbc.execute("CREATE FUNCTION owned_recovery_fail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
                + "IF NEW.farm_id='" + farm + "'::uuid AND NEW.reserved<OLD.reserved THEN RAISE EXCEPTION 'synthetic'; END IF; RETURN NEW; END $$");
        jdbc.execute("CREATE TRIGGER owned_recovery_fail BEFORE UPDATE ON farm_ai_usage_buckets FOR EACH ROW EXECUTE FUNCTION owned_recovery_fail()");
        try { assertThat(recovery.reconcile(clock.instant(), 100)).isZero(); assertThat(state(handle)).isEqualTo("DISPATCHED"); assertThat(counter("reserved")).isEqualTo(1); }
        finally { jdbc.execute("DROP TRIGGER owned_recovery_fail ON farm_ai_usage_buckets"); jdbc.execute("DROP FUNCTION owned_recovery_fail()"); }
        assertThat(recovery.reconcile(clock.instant(), 100)).isEqualTo(1); assertThat(counter("reserved")).isZero();
    }

    @Test void delayedMonthRolloverReleasesOldBucketOnly() {
        clock.set("2026-10-31T23:59:00Z"); var old = dispatched();
        clock.set("2026-11-01T00:15:00Z"); var current = dispatched();
        assertThat(recovery.reconcile(clock.instant(), 100)).isEqualTo(1);
        assertThat(state(old)).isEqualTo("ABANDONED"); assertThat(state(current)).isEqualTo("DISPATCHED");
        assertThat(counter("reserved")).isEqualTo(1);
    }

    @Test void invalidScanBoundsAreRejected() {
        assertThatThrownBy(() -> recovery.reconcile(clock.instant(), 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> recovery.reconcile(clock.instant(), 101)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest @ValueSource(strings = {"confidence", "isHealthy", "processingTimeMs"})
    void missingRequiredPrimitiveIsNotDurableEvidence(String field) {
        var handle = visionReady(owner);
        jdbc.update("UPDATE diagnosis_previews SET result=result-? WHERE id=?", field, handle.operationId());
        assertThat(recovery.reconcile(clock.instant(), 100)).isZero();
        assertThat(state(handle)).isEqualTo("DISPATCHED"); assertThat(visionCounter("used")).isZero();
        expired(); recovery.reconcile(clock.instant(), 100);
        assertThat(state(handle)).isEqualTo("ABANDONED");
    }

    @ParameterizedTest @ValueSource(strings = {"confidence", "isHealthy", "processingTimeMs"})
    void stringCoercionCannotCreateTypedVisionEvidence(String field) {
        var handle = visionReady(owner);
        jdbc.update("UPDATE diagnosis_previews SET result=jsonb_set(result,ARRAY[?]::text[],to_jsonb(?::text)) WHERE id=?",
                field, "isHealthy".equals(field) ? "false" : "1", handle.operationId());
        assertThat(recovery.reconcile(clock.instant(), 100)).isZero();
        assertThat(state(handle)).isEqualTo("DISPATCHED"); assertThat(visionCounter("used")).isZero();
    }

    @Test void commitAcknowledgementLossDoesNotDoubleCharge() {
        var handle = visionReady(owner);
        var ambiguous = new LostRecoveryAck(new DataSourceTransactionManager(jdbc.getDataSource()));
        var faulty = new AiUsageRecoveryService(new AiUsageRepository(jdbc, new EntitlementPolicyCodec()), new AiResultEvidenceReader(jdbc),
                new AiUsageProperties(Duration.ofMinutes(15), Duration.ofMinutes(1), 100, 10), clock, metrics, ambiguous);
        assertThat(faulty.reconcile(clock.instant(), 100)).isZero(); // Committed, but caller cannot assume its acknowledgement.
        assertThat(state(handle)).isEqualTo("SUCCEEDED"); assertThat(visionCounter("used")).isEqualTo(1);
        assertThat(recovery.reconcile(clock.instant(), 100)).isZero(); assertThat(visionCounter("reserved")).isZero();
    }

    @Test void recoveryMetricsContainNoTenantActorKeyOrResultLabels() {
        var handle = dispatched(); expired(); recovery.reconcile(clock.instant(), 100);
        assertThat(metrics.getMeters()).isNotEmpty();
        metrics.getMeters().forEach(meter -> assertThat(meter.getId().getTags()).allSatisfy(tag -> {
            assertThat(tag.getKey()).isIn("meter", "state", "reason");
            assertThat(tag.getValue()).doesNotContain(farm.toString(), owner.toString(), handle.operationId().toString());
        }));
        assertThat(metrics.get("smartcattle.ai.usage.recovery.resolved").tag("state", "ABANDONED").counter().count()).isEqualTo(1);
        assertThat(metrics.get("smartcattle.ai.usage.recovery.pending_age_seconds").summary().max()).isEqualTo(900);
    }

    @Test void scheduledScanUsesConfiguredBatchAndPurgesWithoutExternalWork() {
        policy(5, 5); var old = accepted(); usage.fail(old, AiFailureEvidence.NO_DISPATCH, ErrorCode.SERVICE_UNAVAILABLE);
        clock.set("2027-02-01T12:00:00Z"); dispatched(); dispatched(); dispatched(); clock.set("2027-02-01T12:15:00Z");
        var properties = new AiUsageProperties(Duration.ofMinutes(15), Duration.ofMinutes(1), 2, 10);
        var scheduler = new AiUsageRecoveryScheduler(recovery, properties, clock);
        scheduler.scan();
        assertThat(counter("reserved")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_ai_operations WHERE id=?", Long.class, old.operationId())).isZero();
        scheduler.scan(); assertThat(counter("reserved")).isZero();
    }

    @Test void schedulerSurvivesUnavailableLedgerAndWorksOnNextPass() {
        var handle = dispatched(); expired();
        var scheduler = new AiUsageRecoveryScheduler(recovery, new AiUsageProperties(Duration.ofMinutes(15), Duration.ofMinutes(1), 100, 10), clock);
        jdbc.execute("ALTER TABLE farm_ai_operations RENAME TO owned_temporarily_unavailable_ai_operations");
        try { scheduler.scan(); assertThat(counter("reserved")).isEqualTo(1); }
        finally { jdbc.execute("ALTER TABLE owned_temporarily_unavailable_ai_operations RENAME TO farm_ai_operations"); }
        scheduler.scan(); assertThat(state(handle)).isEqualTo("ABANDONED"); assertThat(counter("reserved")).isZero();
    }

    @Test void twoScheduledInstancesDoNotDoubleRelease() throws Exception {
        var handle = dispatched(); expired(); var properties = new AiUsageProperties(Duration.ofMinutes(15), Duration.ofMinutes(1), 100, 10);
        var a = new AiUsageRecoveryScheduler(recovery, properties, clock);
        var b = new AiUsageRecoveryScheduler(recoverer(), properties, clock);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var left = pool.submit(() -> { assertThat(start.await(10, TimeUnit.SECONDS)).isTrue(); a.scan(); return true; });
            var right = pool.submit(() -> { assertThat(start.await(10, TimeUnit.SECONDS)).isTrue(); b.scan(); return true; });
            start.countDown(); assertThat(left.get(20, TimeUnit.SECONDS)).isTrue(); assertThat(right.get(20, TimeUnit.SECONDS)).isTrue();
        } finally { start.countDown(); }
        assertThat(state(handle)).isEqualTo("ABANDONED"); assertThat(counter("reserved")).isZero();
        assertThat(metrics.get("smartcattle.ai.usage.recovery.resolved").tag("state", "ABANDONED").counter().count()).isEqualTo(1);
    }

    @Test void busyFarmDoesNotBlockOtherDueFarmInTheBatch() throws Exception {
        var busy = dispatched(); UUID otherFarm = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Owned recovery contention fixture')", otherFarm);
        UUID otherOwner = newUser(); addMember(otherFarm, otherOwner, "FARM_OWNER"); UUID otherConversation = conversation(otherFarm, otherOwner);
        login(otherOwner);
        var other = ((Accepted) usage.admit(request(otherFarm, otherOwner, AiOperationKind.AGENT_MESSAGE, otherConversation, key(), "other"))).handle();
        usage.dispatch(other); login(owner); expired();
        var held = new CountDownLatch(1); var release = new CountDownLatch(1); var pool = Executors.newFixedThreadPool(2);
        try {
            var holder = pool.submit(() -> new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())).execute(status -> {
                jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farm);
                held.countDown();
                try { assertThat(release.await(10, TimeUnit.SECONDS)).isTrue(); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
                return true;
            }));
            assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
            var scan = pool.submit(() -> recovery.reconcile(clock.instant(), 100));
            assertThat(scan.get(2, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(state(busy)).isEqualTo("DISPATCHED"); assertThat(state(other)).isEqualTo("ABANDONED");
            release.countDown(); assertThat(holder.get(20, TimeUnit.SECONDS)).isTrue();
            assertThat(recovery.reconcile(clock.instant(), 100)).isEqualTo(1); assertThat(counter("reserved")).isZero();
        } finally {
            release.countDown(); pool.shutdownNow(); assertThat(pool.awaitTermination(20, TimeUnit.SECONDS)).isTrue();
            jdbc.update("DELETE FROM farm_ai_operations WHERE farm_id=?", otherFarm);
            jdbc.update("DELETE FROM farm_ai_usage_buckets WHERE farm_id=?", otherFarm);
        }
    }

    private static final class LostRecoveryAck implements PlatformTransactionManager {
        private final PlatformTransactionManager delegate;
        private final AtomicInteger commits = new AtomicInteger();
        private LostRecoveryAck(PlatformTransactionManager delegate) { this.delegate = delegate; }
        @Override public TransactionStatus getTransaction(TransactionDefinition definition) { return delegate.getTransaction(definition); }
        @Override public void commit(TransactionStatus status) {
            delegate.commit(status);
            if (commits.incrementAndGet() == 2) throw new TransactionSystemException("Synthetic lost acknowledgement");
        }
        @Override public void rollback(TransactionStatus status) { delegate.rollback(status); }
    }

    private AiAdmissionHandle accepted() { return ((Accepted) usage.admit(request(owner, key()))).handle(); }
    private AiAdmissionHandle dispatched() { var handle = accepted(); assertThat(usage.dispatch(handle)).isTrue(); return handle; }
    private void expired() { clock.set("2026-10-15T12:15:00Z"); }
    private long visionCounter(String column) {
        assertThat(column).isIn("used", "reserved");
        return jdbc.queryForObject("SELECT coalesce(sum(" + column + "),0) FROM farm_ai_usage_buckets WHERE farm_id=? AND meter='VISION'", Long.class, farm);
    }
    private AiAdmissionHandle visionReady(UUID actor) {
        UUID cattle = UUID.randomUUID();
        new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())).executeWithoutResult(status -> {
            jdbc.update("INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date) VALUES (?,?,?,'Brahman','MALE','2024-01-01')", cattle, farm, "recovery-" + cattle);
            jdbc.update("INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,initial_weight_kg,initial_health_status,created_by) "
                    + "VALUES (?,?,?,'Purchased','2026-10-01',1000,200,'HEALTHY',?)", UUID.randomUUID(), farm, cattle, owner);
        });
        var handle = ((Accepted) usage.admit(request(farm, owner, AiOperationKind.VISION_PREVIEW, cattle, key(), "note"))).handle();
        usage.dispatch(handle);
        var result = new VisionResult(VisionResult.Label.LSD, 87.5, "test-only", "LSD", "Preliminary label", false, 12.5, "Not a clinical diagnosis");
        var preview = DiagnosisPreview.createWithKey(handle.operationId(), farm, cattle, actor, result, "a".repeat(64), "image/png",
                "farms/" + farm + "/diagnosis-previews/" + handle.operationId() + "/" + "a".repeat(64) + ".png", "note", clock.instant(), Duration.ofMinutes(30));
        new DiagnosisPreviewRepository(jdbc, new ObjectMapper().findAndRegisterModules()).insert(preview);
        return handle;
    }
}
