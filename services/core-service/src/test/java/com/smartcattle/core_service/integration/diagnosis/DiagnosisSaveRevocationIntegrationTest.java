package com.smartcattle.core_service.integration.diagnosis;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.diagnosis.cleanup.DiagnosisImageCleanupWorker;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageStorage;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisPersistenceService;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisPreview;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisPreviewException;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisPreviewRepository;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisRecordRepository;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisService;
import com.smartcattle.core_service.integration.ai.VisionResult;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

/** Real SQL transactions/locks, fake storage only: no AI, R2 or development database calls. */
@SpringBootTest(properties = {"spring.flyway.default-schema=diagnosis_revocation_verify",
        "spring.jpa.properties.hibernate.default_schema=diagnosis_revocation_verify",
        "spring.datasource.hikari.schema=diagnosis_revocation_verify", "app.diagnosis.cleanup.scan-delay=PT24H"})
class DiagnosisSaveRevocationIntegrationTest {
    enum Revocation { FARM, MEMBERSHIP, USER }
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired DiagnosisPreviewRepository previews;
    @Autowired DiagnosisRecordRepository records;
    @Autowired DiagnosisPersistenceService persistence;
    @Autowired DiagnosisService service;
    @Autowired DiagnosisImageCleanupWorker cleanupWorker;
    @Autowired PlatformTransactionManager transactions;
    @MockitoBean DiagnosisImageStorage storage;
    @MockitoBean(name = "aiUsageClock") Clock clock;
    private UUID farm;
    private UUID cattle;
    private User worker;
    private DiagnosisPreview pending;
    private DiagnosisPreview reserved;
    private String permanentKey;

    @BeforeEach void setup() {
        when(clock.instant()).thenAnswer(call -> Instant.now());
        farm = UUID.randomUUID();
        cattle = UUID.randomUUID();
        String name = "diagnosis_race_" + UUID.randomUUID();
        worker = users.saveAndFlush(User.builder().username(name).email(name + "@example.test").password("unused").build());
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Diagnosis race')", farm);
            jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')",
                    UUID.randomUUID(), farm, worker.getId());
            jdbc.update("INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date) VALUES (?,?,'race','Brahman','MALE','2024-01-01')", cattle, farm);
            jdbc.update("""
                    INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,
                        initial_weight_kg,initial_health_status,created_by)
                    VALUES (?,?,?,'Test','2026-01-01',1000,200,'HEALTHY',?)
                    """, UUID.randomUUID(), farm, cattle, worker.getId());
        });
        UUID id = UUID.randomUUID();
        String digest = "a".repeat(64);
        String key = "farms/" + farm + "/diagnosis-previews/" + id + "/" + digest + ".png";
        var result = new VisionResult(VisionResult.Label.HEALTHY, 99.1, "test-model", "HEALTHY",
                "Test result", true, 8.2, "Not a clinical diagnosis");
        pending = DiagnosisPreview.createWithKey(id, farm, cattle, worker.getId(), result, digest,
                "image/png", key, null, Instant.now(), Duration.ofMinutes(15));
        previews.insert(pending);
        permanentKey = "farms/" + farm + "/diagnoses/" + id + "/" + digest + ".png";
    }

    @AfterEach void cleanup() {
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class)).isEqualTo("diagnosis_revocation_verify");
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("DELETE FROM diagnosis_image_cleanup_tasks WHERE object_key LIKE ?", "farms/" + farm + "/%");
            for (String table : List.of("diagnosis_records", "diagnosis_previews", "cattle_intake_records", "cattle", "farm_memberships")) {
                jdbc.update("DELETE FROM " + table + " WHERE farm_id=?", farm);
            }
            jdbc.update("DELETE FROM farms WHERE id=?", farm);
            jdbc.update("DELETE FROM users WHERE id=?", worker.getId());
        });
    }

    @ParameterizedTest @EnumSource(Revocation.class)
    void revocationAfterStoragePromotionDeniesHistoryAndKeepsRecoveryIntent(Revocation revocation) throws Exception {
        doAnswer(call -> { revoke(revocation); return null; }).when(storage).promoteTemporary(anyString(), anyString());
        assertThatThrownBy(() -> authenticated(() -> service.save(farm, pending.id())))
                .isInstanceOfSatisfying(AppException.class, failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        assertRejectedSave();
    }

    @ParameterizedTest @EnumSource(Revocation.class)
    void revocationCommittedWhileFinalSaveWaitsForItsRowLockWins(Revocation revocation) throws Exception {
        reserve();
        AtomicReference<Future<ErrorCode>> save = new AtomicReference<>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                revoke(revocation); // UPDATE locks precisely the authority row, independently of preview.
                save.set(executor.submit(() -> {
                    try { finalizeSave(); return null; }
                    catch (AppException failure) { return failure.getErrorCode(); }
                }));
                awaitLock(blocker, save.get());
            });
            assertThat(save.get().get(15, TimeUnit.SECONDS)).isEqualTo(ErrorCode.FORBIDDEN);
        }
        assertRejectedSave();
    }

    @ParameterizedTest @EnumSource(Revocation.class)
    void admittedFinalSaveHoldsAuthorityUntilCommitAndLaterRevocationDoesNotEraseHistory(Revocation revocation) throws Exception {
        reserve();
        AtomicReference<Future<?>> revoke = new AtomicReference<>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                finalizeSave();
                revoke.set(executor.submit(() -> revoke(revocation)));
                awaitLock(blocker, revoke.get());
                assertThat(records.find(farm, pending.id())).isPresent();
            });
            revoke.get().get(15, TimeUnit.SECONDS);
        }
        assertThat(records.find(farm, pending.id())).isPresent();
        assertThat(previews.find(farm, worker.getId(), pending.id()).orElseThrow().state()).isEqualTo(DiagnosisPreview.State.SAVED);
        assertThatThrownBy(this::finalizeSave).isInstanceOfSatisfying(AppException.class,
                failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        // Internal recovery must not reclaim a committed image after permission revocation.
        assertThat(previews.findDueForCleanup(pending.expiresAt().plusSeconds(600), 25))
                .noneMatch(task -> task.previewId().equals(pending.id()));
    }

    @Test void deniedSaveCleanupRetriesWithoutUserAuthorization() throws Exception {
        doAnswer(call -> { revoke(Revocation.USER); return null; }).when(storage).promoteTemporary(anyString(), anyString());
        assertThatThrownBy(() -> authenticated(() -> service.save(farm, pending.id()))).isInstanceOf(AppException.class);
        assertRejectedSave();
        jdbc.update("UPDATE diagnosis_previews SET lease_expires_at=? WHERE id=?",
                Timestamp.from(pending.createdAt().plusSeconds(1)), pending.id());
        // Worker has a three-minute grace; move the whole fixture's lifetime back, preserving constraints.
        jdbc.update("UPDATE diagnosis_previews SET created_at=created_at-interval '10 minutes', lease_expires_at=lease_expires_at-interval '10 minutes' WHERE id=?", pending.id());
        doThrow(new IllegalStateException("fake storage unavailable")).when(storage).deletePermanent(permanentKey);
        cleanupWorker.scan();
        var retry = previews.find(farm, worker.getId(), pending.id()).orElseThrow();
        assertThat(retry.storageState()).isEqualTo(DiagnosisPreview.StorageState.CLEANUP_PENDING);
        assertThat(retry.cleanupAttemptCount()).isEqualTo(1);
        assertThat(records.find(farm, pending.id())).isEmpty();
        doNothing().when(storage).deletePermanent(permanentKey);
        jdbc.update("UPDATE diagnosis_previews SET next_cleanup_at=? WHERE id=?", Timestamp.from(Instant.now().minusSeconds(1)), pending.id());
        cleanupWorker.scan();
        assertThat(previews.find(farm, worker.getId(), pending.id())).isEmpty();
    }

    @Test void rollbackDoesNotLeaveHistoryOrSuccessfulCleanupIntent() {
        reserve();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> { finalizeSave(); tx.setRollbackOnly(); });
        assertRejectedSave();
    }

    @ParameterizedTest @ValueSource(strings = {"farms", "cattle"})
    void leaseExpiringDuringSqlLockWaitCannotCommitUsingCallerTime(String table) throws Exception {
        reserve();
        // PostgreSQL stores microseconds; use the persisted deadline for an exact boundary test.
        Instant persistedDeadline = previews.find(farm, worker.getId(), pending.id()).orElseThrow().leaseExpiresAt();
        Instant submittedAt = persistedDeadline.minusSeconds(1);
        when(clock.instant()).thenReturn(submittedAt);
        AtomicReference<Future<RuntimeException>> save = new AtomicReference<>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                jdbc.queryForObject("SELECT id FROM " + table + " WHERE id=? FOR UPDATE", UUID.class,
                        table.equals("farms") ? farm : cattle);
                save.set(executor.submit(() -> {
                    try {
                        authenticated(() -> persistence.finalizeSave(farm, worker.getId(), pending.id(), reserved.attemptToken(),
                                permanentKey, submittedAt));
                        return null;
                    } catch (RuntimeException failure) { return failure; }
                }));
                awaitLock(blocker, save.get());
                when(clock.instant()).thenReturn(persistedDeadline);
            });
            assertThat(save.get().get(15, TimeUnit.SECONDS))
                    .isInstanceOfSatisfying(DiagnosisPreviewException.class, failure ->
                            assertThat(failure.reason()).isEqualTo(DiagnosisPreviewException.Reason.STALE_SAVE_ATTEMPT));
        }
        assertRejectedSave();
    }

    private void reserve() {
        reserved = pending.reserve(farm, worker.getId(), UUID.randomUUID(), Instant.now(), Duration.ofMinutes(5));
        assertThat(previews.compareAndSet(pending, reserved)).isTrue();
    }

    private void finalizeSave() {
        try {
            authenticated(() -> persistence.finalizeSave(farm, worker.getId(), pending.id(), reserved.attemptToken(), permanentKey, Instant.now()));
        } catch (RuntimeException failure) { throw failure; }
        catch (Exception failure) { throw new IllegalStateException("Fixture authentication failed", failure); }
    }

    private void revoke(Revocation revocation) {
        switch (revocation) {
            case FARM -> jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", farm);
            case MEMBERSHIP -> jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?", farm, worker.getId());
            case USER -> jdbc.update("UPDATE users SET enabled=false WHERE id=?", worker.getId());
        }
    }

    private void assertRejectedSave() {
        assertThat(records.find(farm, pending.id())).isEmpty();
        assertThat(previews.find(farm, worker.getId(), pending.id()).orElseThrow().state()).isEqualTo(DiagnosisPreview.State.SAVING);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM diagnosis_image_cleanup_tasks WHERE object_key=?", Integer.class, pending.imageObjectKey())).isZero();
    }

    private void awaitLock(int blocker, Future<?> work) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline && !work.isDone()) {
            if (Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc,
                    "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid)))", Boolean.class, blocker))) return;
            try { Thread.sleep(20); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
        }
        assertThat(false).as("operation must actually wait for the fixture's PostgreSQL lock").isTrue();
    }

    private <T> T authenticated(Callable<T> work) throws Exception {
        var attributes = new ServletRequestAttributes(new MockHttpServletRequest());
        RequestContextHolder.setRequestAttributes(attributes);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(worker, null, List.of()));
        try { return work.call(); }
        finally { SecurityContextHolder.clearContext(); RequestContextHolder.resetRequestAttributes(); attributes.requestCompleted(); }
    }
}
