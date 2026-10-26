package com.smartcattle.core_service.integration.diagnosis;

import com.smartcattle.core_service.domain.diagnosis.cleanup.DiagnosisImageCleanupRepository;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageCleanupTask;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {
    "spring.flyway.default-schema=diagnosis_cleanup_verify",
    "spring.jpa.properties.hibernate.default_schema=diagnosis_cleanup_verify",
    "spring.datasource.hikari.schema=diagnosis_cleanup_verify"
})
class DiagnosisImageCleanupRepositoryIntegrationTest {
    private static final Instant NOW = Instant.parse("2026-09-24T12:00:00Z");

    @Autowired DiagnosisImageCleanupRepository repository;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    private final List<String> objectKeys = new ArrayList<>();

    private String temporaryKey(String digest) {
        String key = "farms/%s/diagnosis-previews/%s/%s.png"
            .formatted(UUID.randomUUID(), UUID.randomUUID(), digest);
        objectKeys.add(key);
        return key;
    }

    @AfterEach
    void cleanOnlyRowsCreatedByThisTest() {
        Boolean tableExists = jdbc.queryForObject(
            "SELECT to_regclass('diagnosis_cleanup_verify.diagnosis_image_cleanup_tasks') IS NOT NULL",
            Boolean.class);
        if (Boolean.TRUE.equals(tableExists)) {
            objectKeys.forEach(key -> jdbc.update(
                "DELETE FROM diagnosis_cleanup_verify.diagnosis_image_cleanup_tasks WHERE object_key = ?", key));
        }
    }

    @Test
    void enqueueFindDueOrderingLimitAndDeleteAreDeterministic() {
        String earliest = temporaryKey("a".repeat(64));
        String later = temporaryKey("b".repeat(64));
        String notDue = temporaryKey("c".repeat(64));
        repository.enqueueAfterSuccessfulSave(later, NOW.plusSeconds(20));
        repository.enqueueAfterSuccessfulSave(earliest, NOW);
        repository.enqueueAfterSuccessfulSave(notDue, NOW.plusSeconds(40));

        assertThat(repository.findDue(NOW.plusSeconds(30), 1))
            .containsExactly(new DiagnosisImageCleanupTask(earliest, 0));
        assertThat(repository.findDue(NOW.plusSeconds(30), 10))
            .containsExactly(new DiagnosisImageCleanupTask(earliest, 0),
                new DiagnosisImageCleanupTask(later, 0));
        assertThat(repository.delete(earliest)).isEqualTo(1);
        assertThat(repository.delete(earliest)).isZero();
    }

    @Test
    void deferAdvancesAttemptCountAndMakesTaskDueAtTheRequestedTime() {
        String key = temporaryKey("d".repeat(64));
        Instant retryAt = NOW.plusSeconds(90);
        repository.enqueueAfterSuccessfulSave(key, NOW);

        assertThat(repository.defer(key, retryAt)).isEqualTo(1);
        assertThat(repository.findDue(retryAt.minusSeconds(1), 10)).isEmpty();
        assertThat(repository.findDue(retryAt, 10))
            .containsExactly(new DiagnosisImageCleanupTask(key, 1));
    }

    @Test
    void databaseRejectsPermanentAndMalformedObjectKeys() {
        String permanent = "farms/%s/diagnoses/%s/%s.png"
            .formatted(UUID.randomUUID(), UUID.randomUUID(), "e".repeat(64));
        String malformed = "farms/not-a-farm/diagnosis-previews/%s/%s.png"
            .formatted(UUID.randomUUID(), "f".repeat(64));
        objectKeys.add(permanent);
        objectKeys.add(malformed);

        assertThatThrownBy(() -> repository.enqueueAfterSuccessfulSave(permanent, NOW))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> repository.enqueueAfterSuccessfulSave(malformed, NOW))
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void successfulSaveCleanupTaskRollsBackWithTheEnclosingTransaction() {
        String key = temporaryKey("1".repeat(64));
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            repository.enqueueAfterSuccessfulSave(key, NOW);
            status.setRollbackOnly();
        });

        assertThat(repository.findDue(NOW, 10)).isEmpty();
    }
}
