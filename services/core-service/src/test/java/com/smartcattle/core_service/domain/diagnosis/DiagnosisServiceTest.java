package com.smartcattle.core_service.domain.diagnosis;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.config.properties.DiagnosisProperties;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CattleResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Sex;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Status;
import com.smartcattle.core_service.domain.cattle.repository.CattleRepository;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.integration.ai.VisionClient;
import com.smartcattle.core_service.integration.ai.VisionResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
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
    private final CattleRepository cattle = mock(CattleRepository.class);
    private final VisionClient vision = mock(VisionClient.class);
    private final DiagnosisImageStorage storage = mock(DiagnosisImageStorage.class);
    private final DiagnosisPreviewRepository previews = mock(DiagnosisPreviewRepository.class);
    private final DiagnosisRecordRepository records = mock(DiagnosisRecordRepository.class);
    private final DiagnosisPersistenceService persistence = mock(DiagnosisPersistenceService.class);
    private DiagnosisService service;

    @BeforeEach
    void setUp() {
        var membership = mock(FarmMembership.class);
        var user = mock(User.class);
        when(user.getId()).thenReturn(USER);
        when(membership.getUser()).thenReturn(user);
        when(access.require(FARM, false)).thenReturn(membership);
        when(cattle.get(FARM, CATTLE)).thenReturn(activeCattle());
        service = new DiagnosisService(access, cattle, vision, storage, previews, records, persistence,
            new DiagnosisProperties(Duration.ofMinutes(15), Duration.ofSeconds(30), 5 * 1024 * 1024));
    }

    @Test
    void previewReturnsTheModelSnapshotWithoutCreatingPermanentHistory() {
        byte[] image = png();
        var multipart = new MockMultipartFile("image", "skin.png", "image/png", image);
        when(vision.diagnose(image, "image/png")).thenReturn(RESULT);
        when(storage.putTemporary(anyString(), eq(image), eq("image/png")))
            .thenAnswer(invocation -> new DiagnosisImageStorage.StoredImage(
                invocation.getArgument(0), "image/png", image.length));

        var response = service.preview(FARM, CATTLE, multipart, "observe lesion");

        assertThat(response.cattleId()).isEqualTo(CATTLE);
        assertThat(response.result()).isEqualTo(RESULT);
        assertThat(response.canSave()).isTrue();
        verify(previews).insert(any(DiagnosisPreview.class));
        verifyNoInteractions(records, persistence);
    }

    @Test
    void previewRejectsExitedCattleBeforeCallingVisionOrStorage() {
        when(cattle.get(FARM, CATTLE)).thenReturn(cattle(Status.EXITED));
        var image = new MockMultipartFile("image", "skin.png", "image/png", png());

        assertThatThrownBy(() -> service.preview(FARM, CATTLE, image, null))
            .isInstanceOf(AppException.class);
        verifyNoInteractions(vision, storage, previews);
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
        when(persistence.finalizeSave(eq(FARM), eq(USER), eq(previewId), any(), anyString(), any()))
            .thenReturn(saved);

        var response = service.save(FARM, previewId);

        assertThat(response).isEqualTo(saved);
        verify(storage).promoteTemporary(eq(tempKey), contains("/diagnoses/"));
        verify(persistence).finalizeSave(eq(FARM), eq(USER), eq(previewId), any(), contains("/diagnoses/"), any());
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

    private CattleResponse activeCattle() { return cattle(Status.ACTIVE); }

    private CattleResponse cattle(Status status) {
        return new CattleResponse(CATTLE, FARM, "B-01", "Brahman", Sex.MALE,
            null, 24, status, null, null, null, "Purchased", Instant.now().atZone(ZoneOffset.UTC).toLocalDate(),
            BigDecimal.ONE, BigDecimal.ONE, "HEALTHY", Instant.now(), Instant.now(), null);
    }

    private static byte[] png() { return new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1}; }
}
