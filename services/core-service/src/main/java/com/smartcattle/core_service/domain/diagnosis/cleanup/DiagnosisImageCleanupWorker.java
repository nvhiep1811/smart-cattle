package com.smartcattle.core_service.domain.diagnosis.cleanup;

import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageCleanupTask;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageStorage;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisPreviewCleanupTask;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisPreviewRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.Duration;
import java.util.List;

@Service
@Slf4j
@RequiredArgsConstructor
public class DiagnosisImageCleanupWorker {
    private static final int BATCH_LIMIT = 25;
    private static final Duration CLAIM_LEASE = Duration.ofMinutes(5);

    private final DiagnosisImageCleanupRepository repository;
    private final DiagnosisPreviewRepository previews;
    private final DiagnosisImageStorage storage;
    private final DiagnosisImageCleanupBackoff backoff;

    @Scheduled(fixedDelayString = "${app.diagnosis.cleanup.scan-delay:PT1M}",
        initialDelayString = "${app.diagnosis.cleanup.scan-delay:PT1M}")
    public void scan() {
        scanLegacyOrphans();
        scanPreviewIntents();
    }

    private void scanLegacyOrphans() {
        List<DiagnosisImageCleanupTask> tasks;
        try {
            tasks = repository.findDue(Instant.now(), BATCH_LIMIT);
        } catch (RuntimeException readFailure) {
            log.warn("Diagnosis image cleanup scan could not load due tasks ({})",
                readFailure.getClass().getSimpleName());
            return;
        }

        int retryScheduled = 0;
        int retryMetadataFailures = 0;
        String failureCategory = null;
        String retryMetadataFailureCategory = null;
        for (DiagnosisImageCleanupTask task : tasks) {
            try {
                storage.deleteTemporary(task.objectKey());
                repository.delete(task.objectKey());
            } catch (RuntimeException cleanupFailure) {
                if (failureCategory == null) {
                    failureCategory = cleanupFailure.getClass().getSimpleName();
                }
                try {
                    repository.defer(task.objectKey(),
                        Instant.now().plus(backoff.delayAfterFailure(task.attemptCount())));
                    retryScheduled++;
                } catch (RuntimeException retryFailure) {
                    retryMetadataFailures++;
                    if (retryMetadataFailureCategory == null) {
                        retryMetadataFailureCategory = retryFailure.getClass().getSimpleName();
                    }
                }
            }
        }

        if (failureCategory != null) {
            log.warn("Diagnosis image cleanup batch had failures: tasks={}, retriesScheduled={}, "
                    + "retryMetadataFailures={}, failureCategory={}, retryMetadataFailureCategory={}",
                tasks.size(), retryScheduled, retryMetadataFailures, failureCategory,
                retryMetadataFailureCategory);
        }
    }

    private void scanPreviewIntents() {
        Instant now = Instant.now();
        List<DiagnosisPreviewCleanupTask> tasks;
        try {
            tasks = previews.findDueForCleanup(now, BATCH_LIMIT);
        } catch (RuntimeException readFailure) {
            log.warn("Diagnosis preview cleanup scan could not load due intents ({})",
                readFailure.getClass().getSimpleName());
            return;
        }

        int retryScheduled = 0;
        int retryMetadataFailures = 0;
        String failureCategory = null;
        String retryMetadataFailureCategory = null;
        for (DiagnosisPreviewCleanupTask task : tasks) {
            Instant claimTime = Instant.now();
            if (!previews.claimCleanup(task, claimTime, claimTime.plus(CLAIM_LEASE))) continue;
            try {
                deletePreviewObjects(task);
                previews.deleteAfterCleanup(task.previewId());
            } catch (RuntimeException cleanupFailure) {
                if (failureCategory == null) failureCategory = cleanupFailure.getClass().getSimpleName();
                try {
                    previews.deferCleanup(task.previewId(), Instant.now().plus(backoff.delayAfterFailure(task.attemptCount())));
                    retryScheduled++;
                } catch (RuntimeException retryFailure) {
                    retryMetadataFailures++;
                    if (retryMetadataFailureCategory == null) {
                        retryMetadataFailureCategory = retryFailure.getClass().getSimpleName();
                    }
                }
            }
        }

        if (failureCategory != null) {
            log.warn("Diagnosis preview cleanup batch had failures: tasks={}, retriesScheduled={}, "
                    + "retryMetadataFailures={}, failureCategory={}, retryMetadataFailureCategory={}",
                tasks.size(), retryScheduled, retryMetadataFailures, failureCategory,
                retryMetadataFailureCategory);
        }
    }

    private void deletePreviewObjects(DiagnosisPreviewCleanupTask task) {
        RuntimeException failure = null;
        try {
            storage.deleteTemporary(task.objectKey());
        } catch (RuntimeException cleanupFailure) {
            failure = cleanupFailure;
        }
        try {
            storage.deletePermanent(task.permanentObjectKey());
        } catch (RuntimeException cleanupFailure) {
            if (failure == null) failure = cleanupFailure;
            else failure.addSuppressed(cleanupFailure);
        }
        if (failure != null) throw failure;
    }
}
