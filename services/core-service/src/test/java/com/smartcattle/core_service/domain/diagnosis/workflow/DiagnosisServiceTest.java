package com.smartcattle.core_service.domain.diagnosis.workflow;

import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisDtos;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageStorage;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisPreview;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisStorageException;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.config.properties.DiagnosisProperties;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.cattle.api.CattleStatusLookup;
import com.smartcattle.core_service.domain.cattle.api.CattleStatusLookup.State;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.subscription.usage.AiAdmissionHandle;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Accepted;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Replay;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiResultRef;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import com.smartcattle.core_service.integration.ai.VisionClient;
import com.smartcattle.core_service.integration.ai.VisionResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockMultipartFile;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DiagnosisServiceTest {
    private static final UUID FARM = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID CATTLE = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID USER = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final VisionResult RESULT = new VisionResult(VisionResult.Label.LSD, 87.5, "model-1",
        "LSD", "Preliminary image label", false, 12.5, "Not a clinical diagnosis");

    private final TenantAccessPolicy access = mock(TenantAccessPolicy.class);
    private final CattleStatusLookup cattle = mock(CattleStatusLookup.class);
    private final VisionClient vision = mock(VisionClient.class);
    private final DiagnosisImageStorage storage = mock(DiagnosisImageStorage.class);
    private final DiagnosisPreviewRepository previews = mock(DiagnosisPreviewRepository.class);
    private final DiagnosisRecordRepository records = mock(DiagnosisRecordRepository.class);
    private final DiagnosisPersistenceService persistence = mock(DiagnosisPersistenceService.class);
    private final AiUsageService usage = mock(AiUsageService.class);
    private final AiAdmissionHandle handle = mock(AiAdmissionHandle.class);
    private static final UUID OPERATION = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private DiagnosisPreview uploadIntent;
    private DiagnosisService service;
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();

    @BeforeEach
    void setUp() {
        var membership = mock(FarmMembership.class);
        var user = mock(User.class);
        when(user.getId()).thenReturn(USER);
        when(membership.getUser()).thenReturn(user);
        when(access.require(FARM, false)).thenReturn(membership);
        when(cattle.findStatus(FARM, CATTLE)).thenReturn(Optional.of(State.ACTIVE));
        when(handle.operationId()).thenReturn(OPERATION);
        when(usage.admit(any())).thenReturn(new Accepted(handle));
        when(usage.dispatch(handle)).thenReturn(true);
        doAnswer(invocation -> { uploadIntent = invocation.getArgument(0); return null; })
                .when(previews).insert(any(DiagnosisPreview.class));
        when(persistence.finalizeMeteredPreview(eq(handle), eq(OPERATION), any()))
                .thenAnswer(invocation -> new DiagnosisDtos.PreviewResponse(uploadIntent.id(), uploadIntent.cattleId(),
                        uploadIntent.result(), uploadIntent.createdAt(), uploadIntent.expiresAt(), true));
        service = new DiagnosisService(access, cattle, vision, storage, previews, records, persistence,
            new DiagnosisProperties(Duration.ofMinutes(15), Duration.ofSeconds(30), 5 * 1024 * 1024),
            usage, Clock.systemUTC(), new DiagnosisPreviewMetrics(metrics));
    }

    @Test
    void previewReturnsTheModelSnapshotWithoutCreatingPermanentHistory() {
        byte[] image = png();
        var multipart = new MockMultipartFile("image", "skin.png", "image/png", image);
        when(vision.diagnose(image, "image/png")).thenReturn(RESULT);
        when(storage.putTemporary(anyString(), eq(image), eq("image/png")))
            .thenAnswer(invocation -> new DiagnosisImageStorage.StoredImage(
                invocation.getArgument(0), "image/png", image.length));

        var response = service.preview(FARM, CATTLE, multipart, "observe lesion", "retry-key");

        assertThat(response.cattleId()).isEqualTo(CATTLE);
        assertThat(response.result()).isEqualTo(RESULT.assessedFresh());
        assertThat(response.canSave()).isTrue();
        assertThat(metrics.find("smartcattle.diagnosis.preview.stage.duration")
            .tags("stage", "ai", "outcome", "success", "path", "fresh").timer())
            .as("A successful preview must record a separate AI-stage timer").isNotNull();
        for (String stage : new String[] {"ai", "db_insert", "r2_put", "db_finalize", "total"}) {
            assertThat(metrics.get("smartcattle.diagnosis.preview.stage.duration")
                .tags("stage", stage, "outcome", "success", "path", "fresh").timer().count()).isEqualTo(1);
        }
        verify(previews).insert(any(DiagnosisPreview.class));
        verifyNoInteractions(records);
        verify(persistence).finalizeMeteredPreview(eq(handle), eq(OPERATION), any());
    }

    @Test
    void replayRecordsItsOwnTimingWithoutCallingAiOrStorage() {
        UUID id = UUID.randomUUID();
        String digest = "a".repeat(64);
        var pending = DiagnosisPreview.createWithKey(id, FARM, CATTLE, USER, RESULT, digest,
            "image/png", "farms/" + FARM + "/diagnosis-previews/" + id + "/" + digest + ".png",
            null, Instant.now(), Duration.ofMinutes(15));
        when(usage.admit(any())).thenReturn(new Replay(new AiResultRef(AiOperationKind.VISION_PREVIEW, id, null, null, null)));
        when(previews.find(FARM, USER, id)).thenReturn(Optional.of(pending));

        var response = service.preview(FARM, CATTLE,
            new MockMultipartFile("image", "skin.png", "image/png", png()), null, "same-key");

        assertThat(response.id()).isEqualTo(id);
        assertThat(metrics.get("smartcattle.diagnosis.preview.stage.duration")
            .tags("stage", "replay", "outcome", "success", "path", "replay").timer().count()).isEqualTo(1);
        assertThat(metrics.find("smartcattle.diagnosis.preview.stage.duration").tag("stage", "ai").timer()).isNull();
        assertThat(metrics.find("smartcattle.diagnosis.preview.stage.duration").tag("stage", "r2_put").timer()).isNull();
        verifyNoInteractions(vision, storage, persistence);
        verify(usage, never()).dispatch(any());
    }

    @Test
    void previewPersistsDurableIntentBeforeUploadingTemporaryImage() {
        byte[] image = png();
        var multipart = new MockMultipartFile("image", "skin.png", "image/png", image);
        when(vision.diagnose(image, "image/png")).thenReturn(RESULT);
        when(storage.putTemporary(anyString(), eq(image), eq("image/png")))
            .thenAnswer(invocation -> new DiagnosisImageStorage.StoredImage(
                invocation.getArgument(0), "image/png", image.length));

        service.preview(FARM, CATTLE, multipart, null, "retry-key");

        InOrder order = inOrder(previews, storage);
        ArgumentCaptor<DiagnosisPreview> intent = ArgumentCaptor.forClass(DiagnosisPreview.class);
        order.verify(previews).insert(intent.capture());
        order.verify(storage).putTemporary(anyString(), eq(image), eq("image/png"));
        assertThat(intent.getValue().storageState()).isEqualTo(DiagnosisPreview.StorageState.UPLOADING);
        verify(persistence).finalizeMeteredPreview(eq(handle), eq(intent.getValue().id()), any(Instant.class));
        verify(previews, never()).markStorageReady(any(), any());
    }

    @Test
    void previewDoesNotUploadWhenDurableIntentCannotBePersisted() {
        byte[] image = png();
        var multipart = new MockMultipartFile("image", "skin.png", "image/png", image);
        DataIntegrityViolationException persistenceFailure =
            new DataIntegrityViolationException("Preview insert rejected");
        when(vision.diagnose(image, "image/png")).thenReturn(RESULT);
        doThrow(persistenceFailure).when(previews).insert(any(DiagnosisPreview.class));

        assertThatThrownBy(() -> service.preview(FARM, CATTLE, multipart, null, "retry-key"))
            .isInstanceOfSatisfying(AppException.class, ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));

        verify(previews).insert(any(DiagnosisPreview.class));
        verifyNoInteractions(storage);
    }

    @Test
    void previewLeavesPersistedIntentWhenR2UploadFails() {
        byte[] image = png();
        var multipart = new MockMultipartFile("image", "skin.png", "image/png", image);
        when(vision.diagnose(image, "image/png")).thenReturn(RESULT);
        DiagnosisStorageException storageFailure = new DiagnosisStorageException(DiagnosisStorageException.Reason.TIMEOUT);
        doThrow(storageFailure).when(storage).putTemporary(anyString(), eq(image), eq("image/png"));

        assertThatThrownBy(() -> service.preview(FARM, CATTLE, multipart, null, "retry-key"))
            .isInstanceOf(AppException.class);

        ArgumentCaptor<DiagnosisPreview> intent = ArgumentCaptor.forClass(DiagnosisPreview.class);
        verify(previews).insert(intent.capture());
        assertThat(intent.getValue().storageState()).isEqualTo(DiagnosisPreview.StorageState.UPLOADING);
        // An uncertain PUT keeps its existing lease so cleanup cannot race an in-flight upload.
        verify(previews, never()).markCleanupPending(any(), any(), any(), any());
    }

    @Test
    void previewRejectsOversizedNoteBeforeCallingVisionOrWritingImage() {
        byte[] image = png();
        var multipart = new MockMultipartFile("image", "skin.png", "image/png", image);
        when(vision.diagnose(image, "image/png")).thenReturn(RESULT);
        when(storage.putTemporary(anyString(), eq(image), eq("image/png")))
            .thenAnswer(invocation -> new DiagnosisImageStorage.StoredImage(
                invocation.getArgument(0), "image/png", image.length));

        assertThatThrownBy(() -> service.preview(FARM, CATTLE, multipart, "n".repeat(1001), "retry-key"))
            .isInstanceOfSatisfying(AppException.class,
                exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT))
            .hasMessage("Note is too long");

        verifyNoInteractions(vision, storage, previews);
    }

    @Test
    void previewAcceptsAndPersistsNoteAtMaximumLength() {
        byte[] image = png();
        var multipart = new MockMultipartFile("image", "skin.png", "image/png", image);
        String note = "n".repeat(1000);
        when(vision.diagnose(image, "image/png")).thenReturn(RESULT);
        when(storage.putTemporary(anyString(), eq(image), eq("image/png")))
            .thenAnswer(invocation -> new DiagnosisImageStorage.StoredImage(
                invocation.getArgument(0), "image/png", image.length));

        service.preview(FARM, CATTLE, multipart, note, "retry-key");

        ArgumentCaptor<DiagnosisPreview> preview = ArgumentCaptor.forClass(DiagnosisPreview.class);
        verify(previews).insert(preview.capture());
        assertThat(preview.getValue().note()).isEqualTo(note);
    }

    @Test
    void previewKeepsMalformedImageValidationAheadOfOversizedNoteValidation() {
        var multipart = new MockMultipartFile("image", "skin.png", "image/png", new byte[]{1, 2, 3});

        assertThatThrownBy(() -> service.preview(FARM, CATTLE, multipart, "n".repeat(1001), "retry-key"))
            .isInstanceOf(AppException.class)
            .hasMessage("Image content does not match its media type");

        verifyNoInteractions(vision, storage, previews);
    }

    @Test
    void previewRejectsExitedCattleBeforeCallingVisionOrStorage() {
        when(cattle.findStatus(FARM, CATTLE)).thenReturn(Optional.of(State.INACTIVE));
        var image = new MockMultipartFile("image", "skin.png", "image/png", png());

        assertThatThrownBy(() -> service.preview(FARM, CATTLE, image, null, "retry-key"))
            .isInstanceOfSatisfying(AppException.class, ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        verifyNoInteractions(vision, storage, previews);
    }

    @Test
    void inaccessibleCattleCannotBePreviewedOrRead() {
        when(cattle.findStatus(FARM, CATTLE)).thenReturn(Optional.empty());
        var image = new MockMultipartFile("image", "skin.png", "image/png", png());

        assertThatThrownBy(() -> service.preview(FARM, CATTLE, image, null, "retry-key"))
            .isInstanceOfSatisfying(AppException.class, ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThatThrownBy(() -> service.history(FARM, CATTLE, 0, 10))
            .isInstanceOfSatisfying(AppException.class, ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        verifyNoInteractions(vision, storage, previews, records);
    }

    @Test
    void exitedCattleRetainHistoryButCannotSaveAnEarlierPreview() {
        when(cattle.findStatus(FARM, CATTLE)).thenReturn(Optional.of(State.INACTIVE));
        service.history(FARM, CATTLE, 0, 10);
        verify(records).list(FARM, CATTLE, 0, 10);

        UUID previewId = UUID.randomUUID();
        String digest = "c".repeat(64);
        String tempKey = "farms/" + FARM + "/diagnosis-previews/" + previewId + "/" + digest + ".png";
        var pending = DiagnosisPreview.createWithKey(previewId, FARM, CATTLE, USER, RESULT, digest,
            "image/png", tempKey, null, Instant.now(), Duration.ofMinutes(15));
        when(previews.find(FARM, USER, previewId)).thenReturn(Optional.of(pending));
        assertThatThrownBy(() -> service.save(FARM, previewId))
            .isInstanceOfSatisfying(AppException.class, ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        verifyNoInteractions(storage, persistence);
    }

    @Test
    void savePromotesTheServerOwnedObjectBeforeFinalizingHistory() {
        UUID previewId = UUID.randomUUID();
        String digest = "a".repeat(64);
        String tempKey = "farms/" + FARM + "/diagnosis-previews/" + previewId + "/" + digest + ".png";
        var pending = DiagnosisPreview.createWithKey(previewId, FARM, CATTLE, USER, RESULT, digest,
            "image/png", tempKey, null, Instant.now(), Duration.ofMinutes(15));
        when(previews.find(FARM, USER, previewId)).thenReturn(Optional.of(pending));
        when(previews.compareAndSet(eq(pending), any(DiagnosisPreview.class))).thenReturn(true);
        var saved = new DiagnosisDtos.DiagnosisRecordResponse(previewId, CATTLE, previewId, RESULT,
            Instant.now(), Instant.now());
        when(persistence.finalizeSave(eq(FARM), eq(USER), eq(previewId), any(), anyString(), any(), eq(false)))
            .thenReturn(saved);

        var response = service.save(FARM, previewId);

        assertThat(response).isEqualTo(saved);
        verify(storage).promoteTemporary(eq(tempKey), contains("/diagnoses/"));
        verify(persistence).finalizeSave(eq(FARM), eq(USER), eq(previewId), any(), contains("/diagnoses/"), any(), eq(false));
    }

    @Test
    void storageTimeoutLeavesTheReservationForReconciliation() {
        UUID previewId = UUID.randomUUID();
        String digest = "b".repeat(64);
        String tempKey = "farms/" + FARM + "/diagnosis-previews/" + previewId + "/" + digest + ".png";
        var pending = DiagnosisPreview.createWithKey(previewId, FARM, CATTLE, USER, RESULT, digest,
            "image/png", tempKey, null, Instant.now(), Duration.ofMinutes(15));
        when(previews.find(FARM, USER, previewId)).thenReturn(Optional.of(pending));
        when(previews.compareAndSet(eq(pending), any(DiagnosisPreview.class))).thenReturn(true);
        doThrow(new DiagnosisStorageException(DiagnosisStorageException.Reason.TIMEOUT))
            .when(storage).promoteTemporary(anyString(), anyString());

        assertThatThrownBy(() -> service.save(FARM, previewId))
            .isInstanceOf(AppException.class);
        verify(previews, times(1)).compareAndSet(eq(pending), any(DiagnosisPreview.class));
        verifyNoInteractions(persistence);
    }

    private static byte[] png() { return new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1}; }
}
