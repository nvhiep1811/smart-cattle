package com.smartcattle.core_service.domain.diagnosis.cleanup;

import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageStorage;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisStorageException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class DiagnosisImageCleanupServiceTest {
    private static final String OBJECT_KEY = "farms/11111111-1111-1111-1111-111111111111/"
        + "diagnosis-previews/22222222-2222-2222-2222-222222222222/" + "a".repeat(64) + ".png";

    private final DiagnosisImageCleanupRepository repository = mock(DiagnosisImageCleanupRepository.class);
    private final DiagnosisImageStorage storage = mock(DiagnosisImageStorage.class);
    private DiagnosisImageCleanupService service;

    @BeforeEach
    void setUp() {
        service = new DiagnosisImageCleanupService(repository, storage, new DiagnosisImageCleanupBackoff());
    }

    @Test
    void enqueuesBeforeImmediateDeleteAndRemovesTaskAfterDeleteSucceeds() {
        DataIntegrityViolationException persistenceFailure = new DataIntegrityViolationException("insert rejected");
        var order = inOrder(repository, storage);

        service.cleanupRejectedPreview(OBJECT_KEY, persistenceFailure);

        order.verify(repository).enqueue(eq(OBJECT_KEY), any(Instant.class));
        order.verify(storage).deleteTemporary(OBJECT_KEY);
        order.verify(repository).delete(OBJECT_KEY);
        verifyNoMoreInteractions(repository, storage);
        assertThat(persistenceFailure.getSuppressed()).isEmpty();
    }

    @Test
    void stillAttemptsImmediateDeleteWhenEnqueueFailsAndPreservesBothFailures() {
        DataIntegrityViolationException persistenceFailure = new DataIntegrityViolationException("insert rejected");
        IllegalStateException enqueueFailure = new IllegalStateException("queue unavailable");
        DiagnosisStorageException deleteFailure = new DiagnosisStorageException(DiagnosisStorageException.Reason.UNKNOWN);
        doThrow(enqueueFailure).when(repository).enqueue(eq(OBJECT_KEY), any(Instant.class));
        doThrow(deleteFailure).when(storage).deleteTemporary(OBJECT_KEY);

        service.cleanupRejectedPreview(OBJECT_KEY, persistenceFailure);

        assertThat(persistenceFailure.getSuppressed()).containsExactly(enqueueFailure, deleteFailure);
        verify(storage).deleteTemporary(OBJECT_KEY);
        verify(repository, never()).defer(eq(OBJECT_KEY), any(Instant.class));
        verify(repository, never()).delete(OBJECT_KEY);
    }

    @Test
    void schedulesRetryWhenImmediateDeleteFails() {
        DataIntegrityViolationException persistenceFailure = new DataIntegrityViolationException("insert rejected");
        DiagnosisStorageException deleteFailure = new DiagnosisStorageException(DiagnosisStorageException.Reason.TIMEOUT);
        doThrow(deleteFailure).when(storage).deleteTemporary(OBJECT_KEY);

        service.cleanupRejectedPreview(OBJECT_KEY, persistenceFailure);

        assertThat(persistenceFailure.getSuppressed()).containsExactly(deleteFailure);
        verify(repository).enqueue(eq(OBJECT_KEY), any(Instant.class));
        verify(repository).defer(eq(OBJECT_KEY), any(Instant.class));
        verify(repository, never()).delete(OBJECT_KEY);
    }

    @Test
    void keepsDurableTaskWhenQueueRemovalFailsAfterSuccessfulDelete() {
        DataIntegrityViolationException persistenceFailure = new DataIntegrityViolationException("insert rejected");
        IllegalStateException removalFailure = new IllegalStateException("database unavailable");
        when(repository.delete(OBJECT_KEY)).thenThrow(removalFailure);

        service.cleanupRejectedPreview(OBJECT_KEY, persistenceFailure);

        assertThat(persistenceFailure.getSuppressed()).containsExactly(removalFailure);
        verify(storage).deleteTemporary(OBJECT_KEY);
        verify(repository, never()).defer(eq(OBJECT_KEY), any(Instant.class));
    }

    @Test
    void attachesRetryMetadataFailureWithoutReplacingOriginalPersistenceFailure() {
        DataIntegrityViolationException persistenceFailure = new DataIntegrityViolationException("insert rejected");
        DiagnosisStorageException deleteFailure = new DiagnosisStorageException(DiagnosisStorageException.Reason.UNKNOWN);
        IllegalStateException deferFailure = new IllegalStateException("retry update failed");
        doThrow(deleteFailure).when(storage).deleteTemporary(OBJECT_KEY);
        when(repository.defer(eq(OBJECT_KEY), any(Instant.class))).thenThrow(deferFailure);

        service.cleanupRejectedPreview(OBJECT_KEY, persistenceFailure);

        assertThat(persistenceFailure.getSuppressed()).containsExactly(deleteFailure, deferFailure);
    }
}
