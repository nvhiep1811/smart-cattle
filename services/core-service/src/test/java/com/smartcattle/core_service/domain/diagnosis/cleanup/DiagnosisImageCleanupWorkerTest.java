package com.smartcattle.core_service.domain.diagnosis.cleanup;

import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageCleanupTask;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageStorage;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisPreview;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisPreviewCleanupTask;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisStorageException;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisPreviewRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class DiagnosisImageCleanupWorkerTest {
    private final DiagnosisImageCleanupRepository repository = mock(DiagnosisImageCleanupRepository.class);
    private final DiagnosisPreviewRepository previews = mock(DiagnosisPreviewRepository.class);
    private final DiagnosisImageStorage storage = mock(DiagnosisImageStorage.class);
    private DiagnosisImageCleanupWorker worker;

    @BeforeEach
    void setUp() {
        when(previews.findDueForCleanup(any(Instant.class), eq(25))).thenReturn(List.of());
        worker = new DiagnosisImageCleanupWorker(repository, previews, storage, new DiagnosisImageCleanupBackoff());
    }

    @Test
    void emptyQueueIsAValidNoOp() {
        when(repository.findDue(any(Instant.class), eq(25))).thenReturn(List.of());

        worker.scan();

        verify(repository).findDue(any(Instant.class), eq(25));
        verify(previews).findDueForCleanup(any(Instant.class), eq(25));
        verifyNoMoreInteractions(repository, previews, storage);
    }

    @Test
    void limitsEachScanToTwentyFiveTasksAndDeletesEachSuccessfulObject() {
        List<DiagnosisImageCleanupTask> tasks = IntStream.range(0, 25)
            .mapToObj(index -> new DiagnosisImageCleanupTask("temporary-" + index, 0))
            .toList();
        when(repository.findDue(any(Instant.class), eq(25))).thenReturn(tasks);

        worker.scan();

        verify(repository).findDue(any(Instant.class), eq(25));
        tasks.forEach(task -> {
            verify(storage).deleteTemporary(task.objectKey());
            verify(repository).delete(task.objectKey());
        });
    }

    @Test
    void defersProviderFailureUsingTheTaskAttemptCount() {
        String key = "temporary-failed";
        when(repository.findDue(any(Instant.class), eq(25)))
            .thenReturn(List.of(new DiagnosisImageCleanupTask(key, 2)));
        doThrow(new DiagnosisStorageException(DiagnosisStorageException.Reason.TIMEOUT))
            .when(storage).deleteTemporary(key);
        Instant before = Instant.now();

        worker.scan();

        var retryAt = ArgumentCaptor.forClass(Instant.class);
        verify(repository).defer(eq(key), retryAt.capture());
        assertThat(retryAt.getValue()).isBetween(before.plus(Duration.ofMinutes(2)),
            Instant.now().plus(Duration.ofMinutes(2)));
        verify(repository, never()).delete(key);
    }

    @Test
    void capsRetryDelayAndToleratesRowsRemovedByAnotherWorker() {
        String failedKey = "temporary-failed";
        String alreadyRemovedKey = "temporary-already-removed";
        when(repository.findDue(any(Instant.class), eq(25))).thenReturn(List.of(
            new DiagnosisImageCleanupTask(failedKey, 7), new DiagnosisImageCleanupTask(alreadyRemovedKey, 0)));
        doThrow(new DiagnosisStorageException(DiagnosisStorageException.Reason.UNKNOWN))
            .when(storage).deleteTemporary(failedKey);
        when(repository.delete(alreadyRemovedKey)).thenReturn(0);

        worker.scan();

        var retryAt = ArgumentCaptor.forClass(Instant.class);
        verify(repository).defer(eq(failedKey), retryAt.capture());
        assertThat(retryAt.getValue()).isBetween(Instant.now().plus(Duration.ofHours(1)).minusSeconds(1),
            Instant.now().plus(Duration.ofHours(1)).plusSeconds(1));
        verify(repository).delete(alreadyRemovedKey);
    }

    @Test
    void oneRetryMetadataFailureDoesNotStopTheRemainingBatch() {
        String firstKey = "temporary-first";
        String secondKey = "temporary-second";
        when(repository.findDue(any(Instant.class), eq(25))).thenReturn(List.of(
            new DiagnosisImageCleanupTask(firstKey, 0), new DiagnosisImageCleanupTask(secondKey, 0)));
        doThrow(new DiagnosisStorageException(DiagnosisStorageException.Reason.UNKNOWN))
            .when(storage).deleteTemporary(firstKey);
        when(repository.defer(eq(firstKey), any(Instant.class))).thenThrow(new IllegalStateException("database down"));

        assertThatCode(() -> worker.scan()).doesNotThrowAnyException();

        verify(storage).deleteTemporary(firstKey);
        verify(repository).defer(eq(firstKey), any(Instant.class));
        verify(storage).deleteTemporary(secondKey);
        verify(repository).delete(secondKey);
    }

    @Test
    void expiredPreviewIntentIsClaimedDeletedAndRemovedOnlyAfterR2Delete() {
        UUID previewId = UUID.randomUUID();
        UUID farmId = UUID.randomUUID();
        DiagnosisPreviewCleanupTask task = new DiagnosisPreviewCleanupTask(previewId, farmId,
            "farms/temporary", 4, 0, DiagnosisPreview.StorageState.READY,
            DiagnosisPreview.State.PENDING_SAVE, null, null, "farms/permanent");
        when(previews.findDueForCleanup(any(Instant.class), eq(25))).thenReturn(List.of(task));
        when(previews.claimCleanup(eq(task), any(Instant.class), any(Instant.class))).thenReturn(true);

        worker.scan();

        verify(storage).deleteTemporary(task.objectKey());
        verify(storage).deletePermanent(task.permanentObjectKey());
        verify(previews).deleteAfterCleanup(previewId);
        verify(previews, never()).deferCleanup(eq(previewId), any(Instant.class));
    }

    @Test
    void failedPreviewObjectDeleteKeepsIntentAndSchedulesRetry() {
        UUID previewId = UUID.randomUUID();
        DiagnosisPreviewCleanupTask task = new DiagnosisPreviewCleanupTask(previewId, UUID.randomUUID(),
            "farms/temporary", 4, 2, DiagnosisPreview.StorageState.CLEANUP_PENDING,
            DiagnosisPreview.State.EXPIRED, null, UUID.randomUUID(), "farms/permanent");
        when(previews.findDueForCleanup(any(Instant.class), eq(25))).thenReturn(List.of(task));
        when(previews.claimCleanup(eq(task), any(Instant.class), any(Instant.class))).thenReturn(true);
        doThrow(new DiagnosisStorageException(DiagnosisStorageException.Reason.TIMEOUT))
            .when(storage).deleteTemporary(task.objectKey());
        Instant before = Instant.now();

        worker.scan();

        ArgumentCaptor<Instant> retryAt = ArgumentCaptor.forClass(Instant.class);
        verify(previews).deferCleanup(eq(previewId), retryAt.capture());
        assertThat(retryAt.getValue()).isBetween(before.plus(Duration.ofMinutes(2)),
            Instant.now().plus(Duration.ofMinutes(2)));
        verify(previews, never()).deleteAfterCleanup(previewId);
    }

    @Test
    void permanentObjectFailureKeepsIntentEvenWhenTemporaryDeleteSucceeded() {
        UUID previewId = UUID.randomUUID();
        DiagnosisPreviewCleanupTask task = new DiagnosisPreviewCleanupTask(previewId, UUID.randomUUID(),
            "farms/temporary", 4, 1, DiagnosisPreview.StorageState.CLEANUP_PENDING,
            DiagnosisPreview.State.EXPIRED, Instant.now().minusSeconds(300), UUID.randomUUID(), "farms/permanent");
        when(previews.findDueForCleanup(any(Instant.class), eq(25))).thenReturn(List.of(task));
        when(previews.claimCleanup(eq(task), any(Instant.class), any(Instant.class))).thenReturn(true);
        doThrow(new DiagnosisStorageException(DiagnosisStorageException.Reason.TIMEOUT))
            .when(storage).deletePermanent(task.permanentObjectKey());

        worker.scan();

        verify(storage).deleteTemporary(task.objectKey());
        verify(storage).deletePermanent(task.permanentObjectKey());
        verify(previews).deferCleanup(eq(previewId), any(Instant.class));
        verify(previews, never()).deleteAfterCleanup(previewId);
    }

    @Test
    void permanentDeleteIsAttemptedEvenWhenTemporaryDeleteFails() {
        UUID previewId = UUID.randomUUID();
        DiagnosisPreviewCleanupTask task = new DiagnosisPreviewCleanupTask(previewId, UUID.randomUUID(),
            "farms/temporary", 4, 1, DiagnosisPreview.StorageState.CLEANUP_PENDING,
            DiagnosisPreview.State.EXPIRED, Instant.now().minusSeconds(300), UUID.randomUUID(), "farms/permanent");
        when(previews.findDueForCleanup(any(Instant.class), eq(25))).thenReturn(List.of(task));
        when(previews.claimCleanup(eq(task), any(Instant.class), any(Instant.class))).thenReturn(true);
        doThrow(new DiagnosisStorageException(DiagnosisStorageException.Reason.TIMEOUT))
            .when(storage).deleteTemporary(task.objectKey());

        worker.scan();

        verify(storage).deleteTemporary(task.objectKey());
        verify(storage).deletePermanent(task.permanentObjectKey());
        verify(previews).deferCleanup(eq(previewId), any(Instant.class));
        verify(previews, never()).deleteAfterCleanup(previewId);
    }
}
