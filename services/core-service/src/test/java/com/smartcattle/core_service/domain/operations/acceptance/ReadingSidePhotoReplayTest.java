package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.shared.SkinImages;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class ReadingSidePhotoReplayTest {
    @Test
    void dryRunCountsExpiredRowsWithoutDeletingOrQueueingFiles() {
        var photos = mock(ReadingSkinRepository.class);
        var clock = mock(OperationsClock.class);
        var now = LocalDateTime.now();
        when(clock.now()).thenReturn(now);
        var images = mock(SkinImages.class);
        var tx = mock(PlatformTransactionManager.class);
        new ReadingSidePhotoService(new ReadingSidePhotoService.ExpiryPolicy(true),
                null, null, null, null, photos, images, clock, tx).expire();
        verify(photos).expiredCount(now);
        verifyNoMoreInteractions(photos, images, tx);
    }

    @Test
    void anOldDeterministicIdStillReplaysButOnlyForTheOriginalPhoto() throws Exception {
        UUID farm = UUID.randomUUID(), actor = UUID.randomUUID(), cow = UUID.randomUUID();
        UUID id = UUID.nameUUIDFromBytes((farm + ":" + actor + ":" + cow + ":legacy").getBytes(StandardCharsets.UTF_8));
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB), "png", bytes);
        var file = new MockMultipartFile("image", "side.png", "image/png", bytes.toByteArray());
        var original = SkinImages.read(file);
        var guard = mock(FarmCommandGuard.class);
        when(guard.authorize(farm, false)).thenReturn(actor);
        when(guard.lock(farm, false)).thenReturn(actor);
        var readings = mock(ReadingsRepository.class);
        when(readings.activeCode(farm, cow)).thenReturn(Optional.of("cow"));
        var photos = mock(ReadingSkinRepository.class);
        when(photos.sidePhoto(farm, id)).thenReturn(Optional.of(new ReadingSkinRepository.SidePhoto(id, cow, "LEFT",
                SkinImages.permanentKey(farm, id, original), "image/png", actor, UUID.randomUUID(), LocalDateTime.now(), null)));
        var service = new ReadingSidePhotoService(new ReadingSidePhotoService.ExpiryPolicy(false),
                guard, null, readings, null, photos, null, null, mock(PlatformTransactionManager.class));
        assertThat(service.upload(farm, cow, "LEFT", file, "legacy").id()).isEqualTo(id);
        assertThatThrownBy(() -> service.upload(farm, cow, "RIGHT", file, "legacy")).isInstanceOfSatisfying(
                AppException.class, error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
    }
}
