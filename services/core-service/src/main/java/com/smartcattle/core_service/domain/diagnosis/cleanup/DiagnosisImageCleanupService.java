package com.smartcattle.core_service.domain.diagnosis.cleanup;

import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageStorage;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.time.Instant;

@Service
@Slf4j
@RequiredArgsConstructor
public class DiagnosisImageCleanupService {
    private final DiagnosisImageCleanupRepository repository;
    private final DiagnosisImageStorage storage;
    private final DiagnosisImageCleanupBackoff backoff;

    public void cleanupRejectedPreview(String objectKey, DataIntegrityViolationException persistenceFailure) {
        boolean queued = false;
        try {
            repository.enqueue(objectKey, Instant.now());
            queued = true;
        } catch (RuntimeException enqueueFailure) {
            recordCleanupFailure(persistenceFailure, "enqueue", enqueueFailure);
        }

        try {
            storage.deleteTemporary(objectKey);
        } catch (RuntimeException deleteFailure) {
            recordCleanupFailure(persistenceFailure, "immediate delete", deleteFailure);
            if (queued) {
                try {
                    repository.defer(objectKey, Instant.now().plus(backoff.delayAfterFailure(0)));
                } catch (RuntimeException deferFailure) {
                    recordCleanupFailure(persistenceFailure, "retry scheduling", deferFailure);
                }
            }
            return;
        }

        if (queued) {
            try {
                repository.delete(objectKey);
            } catch (RuntimeException removeFailure) {
                recordCleanupFailure(persistenceFailure, "queue removal", removeFailure);
            }
        }
    }

    private void recordCleanupFailure(DataIntegrityViolationException persistenceFailure, String phase,
                                     RuntimeException cleanupFailure) {
        if (persistenceFailure != cleanupFailure) {
            persistenceFailure.addSuppressed(cleanupFailure);
        }
        log.warn("Temporary diagnosis image cleanup {} failed ({})", phase,
            cleanupFailure.getClass().getSimpleName());
    }
}
