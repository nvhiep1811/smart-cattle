package com.smartcattle.core_service.integration.diagnosis;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisPreview;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisPreviewCleanupTask;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisPreviewRepository;
import com.smartcattle.core_service.integration.ai.VisionResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"spring.flyway.default-schema=phase1e_preview_verify",
    "spring.jpa.properties.hibernate.default_schema=phase1e_preview_verify",
    "spring.datasource.hikari.schema=phase1e_preview_verify"})
@AutoConfigureMockMvc
class DiagnosisPreviewPersistenceIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired DiagnosisPreviewRepository repository;
    @Autowired PlatformTransactionManager transactions;
    private final List<Owner> owners = new ArrayList<>();
    private static final Instant NOW = Instant.parse("2026-09-11T12:00:00Z");
    private record Owner(UUID farm, UUID user, String token, UUID cattle) {}

    private Owner owner() throws Exception {
        String name = "preview_" + UUID.randomUUID().toString().replace("-", "");
        JsonNode account = json.readTree(mvc.perform(post("/test/farms").with(r -> {
                r.setRemoteAddr(name); return r;
            }).contentType("application/json").content(json.writeValueAsString(Map.of("username", name,
                "email", name + "@example.test", "password", "StrongPass!123", "farmName", name))))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        UUID farm = UUID.fromString(account.at("/user/memberships/0/farmId").asText());
        UUID user = UUID.fromString(account.at("/user/id").asText());
        String token = account.path("token").asText();
        owners.add(new Owner(farm, user, token, null));
        JsonNode cattle = json.readTree(mvc.perform(post("/cattle").header("Authorization", "Bearer " + token)
                .header("X-Farm-Id", farm).header("Idempotency-Key", UUID.randomUUID()).contentType("application/json")
                .content(json.writeValueAsString(Map.of("code", name, "breed", "Brahman", "sex", "MALE",
                    "birthDate", "2024-01-01", "source", "Purchased", "entryDate", "2026-01-01",
                    "purchasePrice", 1000, "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"))))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        return new Owner(farm, user, token, UUID.fromString(cattle.path("id").asText()));
    }

    private DiagnosisPreview preview(Owner owner) {
        return DiagnosisPreview.create(UUID.randomUUID(), owner.farm(), owner.cattle(), owner.user(),
            new VisionResult(VisionResult.Label.LSD, 87.5, "test-only", "LSD", "Preliminary image label",
                false, 12.5, "Not a clinical diagnosis"), "a".repeat(64), "image/png", "User note", NOW, Duration.ofMinutes(15));
    }

    @AfterEach void cleanup() {
        assertThat(jdbc.queryForObject("select current_schema()", String.class)).isEqualTo("phase1e_preview_verify");
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            for (Owner owner : owners) {
                for (String table : List.of("diagnosis_previews", "expense_records", "operations_audit_logs", "cattle_batch_memberships", "cattle_audit_logs",
                    "cattle_command_receipts", "cattle_intake_records", "cattle", "farm_subscriptions", "farm_memberships")) {
                    jdbc.update("delete from " + table + " where farm_id=?", owner.farm());
                }
                jdbc.update("delete from sync_change_logs where farm_id=?", owner.farm());
                jdbc.update("delete from sync_farm_counters where farm_id=?", owner.farm());
                jdbc.update("delete from farms where id=?", owner.farm());
                jdbc.update("delete from users where id=?", owner.user());
            }
        });
    }

    @Test void roundTripPreservesSnapshotAndQueriesAreScopedToFarmAndInitiator() throws Exception {
        var owner = owner();
        var value = preview(owner);
        repository.insert(value);
        assertThat(repository.find(owner.farm(), owner.user(), value.id())).contains(value);
        assertThat(repository.find(UUID.randomUUID(), owner.user(), value.id())).isEmpty();
        assertThat(repository.find(owner.farm(), UUID.randomUUID(), value.id())).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from health_records where farm_id=?", Integer.class, owner.farm())).isZero();
    }

    @Test void uploadIntentPersistsBeforeStorageAndRemainsClaimableForCleanup() throws Exception {
        var owner = owner();
        UUID previewId = UUID.randomUUID();
        String digest = "b".repeat(64);
        String key = "farms/%s/diagnosis-previews/%s/%s.png".formatted(owner.farm(), previewId, digest);
        var intent = DiagnosisPreview.createUploadingWithKey(previewId, owner.farm(), owner.cattle(), owner.user(),
            preview(owner).result(), digest, "image/png", key, null, NOW, Duration.ofMinutes(15), Duration.ofMinutes(5));
        repository.insert(intent);

        assertThat(repository.find(owner.farm(), owner.user(), previewId)).contains(intent);
        assertThat(repository.findDueForCleanup(NOW.plus(Duration.ofMinutes(4)), 25)).isEmpty();
        var due = repository.findDueForCleanup(NOW.plus(Duration.ofMinutes(5)), 25);
        assertThat(due).containsExactly(new DiagnosisPreviewCleanupTask(previewId, owner.farm(), key, 0, 0,
            DiagnosisPreview.StorageState.UPLOADING, DiagnosisPreview.State.PENDING_SAVE, null, null,
            "farms/%s/diagnoses/%s/%s.png".formatted(owner.farm(), previewId, digest)));

        assertThat(repository.claimCleanup(due.getFirst(), NOW.plus(Duration.ofMinutes(5)),
            NOW.plus(Duration.ofMinutes(10)))).isTrue();
        var retained = repository.find(owner.farm(), owner.user(), previewId).orElseThrow();
        assertThat(retained.storageState()).isEqualTo(DiagnosisPreview.StorageState.CLEANUP_PENDING);
        assertThat(repository.deleteAfterCleanup(previewId)).isEqualTo(1);
        assertThat(repository.find(owner.farm(), owner.user(), previewId)).isEmpty();
    }

    @Test void readyPreviewBecomesCleanupIntentOnlyAfterItsExpiry() throws Exception {
        var owner = owner();
        UUID previewId = UUID.randomUUID();
        String digest = "c".repeat(64);
        String key = "farms/%s/diagnosis-previews/%s/%s.png".formatted(owner.farm(), previewId, digest);
        var intent = DiagnosisPreview.createUploadingWithKey(previewId, owner.farm(), owner.cattle(), owner.user(),
            preview(owner).result(), digest, "image/png", key, null, NOW, Duration.ofMinutes(15), Duration.ofMinutes(5));
        repository.insert(intent);

        assertThat(repository.markStorageReady(intent, NOW.plusSeconds(30))).isTrue();
        assertThat(repository.findDueForCleanup(NOW.plus(Duration.ofMinutes(14)), 25)).isEmpty();
        var due = repository.findDueForCleanup(NOW.plus(Duration.ofMinutes(15)), 25);
        assertThat(due).singleElement().satisfies(task -> {
            assertThat(task.previewId()).isEqualTo(previewId);
            assertThat(task.storageState()).isEqualTo(DiagnosisPreview.StorageState.READY);
            assertThat(task.previewState()).isEqualTo(DiagnosisPreview.State.PENDING_SAVE);
        });
    }

    @Test void staleSavingPreviewBecomesFencedCleanupIntentAfterLeaseAndStorageGrace() throws Exception {
        var owner = owner();
        var pending = preview(owner);
        repository.insert(pending);
        var saving = pending.reserve(owner.farm(), owner.user(), UUID.randomUUID(), NOW, Duration.ofSeconds(30));
        assertThat(repository.compareAndSet(pending, saving)).isTrue();

        Instant leaseExpiredAt = saving.leaseExpiresAt();
        assertThat(repository.findDueForCleanup(leaseExpiredAt.plus(Duration.ofMinutes(3)).minusSeconds(1), 25))
            .isEmpty();

        Instant cleanupAt = leaseExpiredAt.plus(Duration.ofMinutes(3));
        var due = repository.findDueForCleanup(cleanupAt, 25);
        assertThat(due).singleElement().satisfies(task -> {
            assertThat(task.previewId()).isEqualTo(saving.id());
            assertThat(task.previewState()).isEqualTo(DiagnosisPreview.State.SAVING);
            assertThat(task.leaseExpiresAt()).isEqualTo(leaseExpiredAt);
            assertThat(task.attemptToken()).isEqualTo(saving.attemptToken());
            assertThat(task.permanentObjectKey()).isEqualTo("farms/%s/diagnoses/%s/%s.png"
                .formatted(owner.farm(), saving.id(), saving.imageSha256()));
        });

        var task = due.getFirst();
        assertThat(repository.claimCleanup(task, cleanupAt, cleanupAt.plus(Duration.ofMinutes(5)))).isTrue();
        var fenced = repository.find(owner.farm(), owner.user(), saving.id()).orElseThrow();
        assertThat(fenced.state()).isEqualTo(DiagnosisPreview.State.EXPIRED);
        assertThat(fenced.attemptToken()).isNull();
        assertThat(fenced.leaseExpiresAt()).isNull();
        assertThat(fenced.storageState()).isEqualTo(DiagnosisPreview.StorageState.CLEANUP_PENDING);
        var lateCompletion = saving.complete(saving.attemptToken(), leaseExpiredAt.minusSeconds(1));
        assertThat(repository.compareAndSet(saving, lateCompletion)).isFalse();
        assertThat(repository.claimCleanup(task, cleanupAt, cleanupAt.plus(Duration.ofMinutes(5)))).isFalse();
    }

    @Test void simultaneousReservationsHaveExactlyOneDatabaseWinner() throws Exception {
        var owner = owner();
        var pending = preview(owner);
        repository.insert(pending);
        var left = pending.reserve(owner.farm(), owner.user(), UUID.randomUUID(), NOW, Duration.ofSeconds(30));
        var right = pending.reserve(owner.farm(), owner.user(), UUID.randomUUID(), NOW, Duration.ofSeconds(30));
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> { assertThat(start.await(5, TimeUnit.SECONDS)).isTrue(); return repository.compareAndSet(pending, left); });
            var second = executor.submit(() -> { assertThat(start.await(5, TimeUnit.SECONDS)).isTrue(); return repository.compareAndSet(pending, right); });
            start.countDown();
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS))).containsExactlyInAnyOrder(true, false);
        }
        var current = repository.find(owner.farm(), owner.user(), pending.id()).orElseThrow();
        assertThat(current.version()).isEqualTo(1);
        assertThat(current.attemptToken()).isIn(left.attemptToken(), right.attemptToken());
    }

    @Test void lateCompletionCannotOverwriteANewerReservation() throws Exception {
        var owner = owner();
        var pending = preview(owner);
        repository.insert(pending);
        var first = pending.reserve(owner.farm(), owner.user(), UUID.randomUUID(), NOW, Duration.ofSeconds(30));
        assertThat(repository.compareAndSet(pending, first)).isTrue();
        var takeover = first.reserve(owner.farm(), owner.user(), UUID.randomUUID(), NOW.plusSeconds(30), Duration.ofSeconds(30));
        assertThat(repository.compareAndSet(first, takeover)).isTrue();
        var staleCompletion = first.complete(first.attemptToken(), NOW.plusSeconds(1));
        assertThat(repository.compareAndSet(first, staleCompletion)).isFalse();
        assertThat(repository.find(owner.farm(), owner.user(), pending.id())).contains(takeover);
    }

    @Test void rollbackRestoresReservationInsteadOfReportingSaved() throws Exception {
        var owner = owner();
        var pending = preview(owner);
        repository.insert(pending);
        var reserved = pending.reserve(owner.farm(), owner.user(), UUID.randomUUID(), NOW, Duration.ofSeconds(30));
        repository.compareAndSet(pending, reserved);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            assertThat(repository.compareAndSet(reserved, reserved.complete(reserved.attemptToken(), NOW.plusSeconds(1)))).isTrue();
            tx.setRollbackOnly();
        });
        assertThat(repository.find(owner.farm(), owner.user(), pending.id())).contains(reserved);
    }

    @Test void databaseRejectsCrossFarmCattleAndImpossibleState() throws Exception {
        var a = owner();
        var b = owner();
        var invalid = DiagnosisPreview.create(UUID.randomUUID(), a.farm(), b.cattle(), a.user(), preview(a).result(),
            "a".repeat(64), "image/png", null, NOW, Duration.ofMinutes(15));
        assertThatThrownBy(() -> repository.insert(invalid)).isInstanceOf(DataIntegrityViolationException.class);
        var pending = preview(a);
        repository.insert(pending);
        assertThatThrownBy(() -> jdbc.update("update diagnosis_previews set state='SAVED' where id=?", pending.id()))
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test void repositoryRejectsSkippingReservationAndReopeningSavedState() throws Exception {
        var owner = owner();
        var pending = preview(owner);
        repository.insert(pending);
        var skipped = new DiagnosisPreview(pending.id(), pending.farmId(), pending.cattleId(), pending.createdBy(),
            pending.result(), pending.imageSha256(), pending.mediaType(), pending.note(), pending.createdAt(), pending.expiresAt(),
            DiagnosisPreview.State.SAVED, 1, UUID.randomUUID(), null, pending.id());
        assertThatThrownBy(() -> repository.compareAndSet(pending, skipped))
            .isInstanceOf(InvalidDataAccessApiUsageException.class).hasRootCauseInstanceOf(IllegalArgumentException.class);
        var reserved = pending.reserve(owner.farm(), owner.user(), UUID.randomUUID(), NOW, Duration.ofSeconds(30));
        assertThat(repository.compareAndSet(pending, reserved)).isTrue();
        var saved = reserved.complete(reserved.attemptToken(), NOW.plusSeconds(1));
        assertThat(repository.compareAndSet(reserved, saved)).isTrue();
        var reopened = new DiagnosisPreview(pending.id(), pending.farmId(), pending.cattleId(), pending.createdBy(),
            pending.result(), pending.imageSha256(), pending.mediaType(), pending.note(), pending.createdAt(), pending.expiresAt(),
            DiagnosisPreview.State.PENDING_SAVE, 3, null, null, null);
        assertThatThrownBy(() -> repository.compareAndSet(saved, reopened))
            .isInstanceOf(InvalidDataAccessApiUsageException.class).hasRootCauseInstanceOf(IllegalArgumentException.class);
        assertThat(repository.find(owner.farm(), owner.user(), pending.id())).contains(saved);
    }

    @Test void transitionCannotReplaceTheModelResultOrImageDigest() throws Exception {
        var owner = owner();
        var pending = preview(owner);
        repository.insert(pending);
        var reserved = pending.reserve(owner.farm(), owner.user(), UUID.randomUUID(), NOW, Duration.ofSeconds(30));
        var changed = new DiagnosisPreview(reserved.id(), reserved.farmId(), reserved.cattleId(), reserved.createdBy(),
            reserved.result(), "b".repeat(64), reserved.mediaType(), reserved.note(), reserved.createdAt(), reserved.expiresAt(),
            reserved.state(), reserved.version(), reserved.attemptToken(), reserved.leaseExpiresAt(), reserved.diagnosisId());
        assertThatThrownBy(() -> repository.compareAndSet(pending, changed))
            .isInstanceOf(InvalidDataAccessApiUsageException.class).hasRootCauseInstanceOf(IllegalArgumentException.class);
        var changedResult = new DiagnosisPreview(reserved.id(), reserved.farmId(), reserved.cattleId(), reserved.createdBy(),
            new VisionResult(VisionResult.Label.HEALTHY, 99, "different-model", "HEALTHY", "Altered", true, 1, "Altered"),
            reserved.imageSha256(), reserved.mediaType(), reserved.note(), reserved.createdAt(), reserved.expiresAt(),
            reserved.state(), reserved.version(), reserved.attemptToken(), reserved.leaseExpiresAt(), reserved.diagnosisId());
        assertThatThrownBy(() -> repository.compareAndSet(pending, changedResult))
            .isInstanceOf(InvalidDataAccessApiUsageException.class).hasRootCauseInstanceOf(IllegalArgumentException.class);
        assertThat(repository.find(owner.farm(), owner.user(), pending.id())).contains(pending);
    }
}
