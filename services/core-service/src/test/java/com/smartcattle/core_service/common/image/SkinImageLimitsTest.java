package com.smartcattle.core_service.common.image;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.shared.SkinImages;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SkinImageLimitsTest {
    @Test
    void acceptsThePixelBoundaryButNotOneMoreRowOrInvalidDimensions() {
        assertThat(Thumbnails.allowedDimensions(5000, 4000)).isTrue();
        assertThat(Thumbnails.allowedDimensions(5000, 4001)).isFalse();
        assertThat(Thumbnails.allowedDimensions(1, 8193)).isFalse();
        assertThat(Thumbnails.allowedDimensions(1, 0)).isFalse();
        assertThat(Thumbnails.allowedDimensions(Integer.MAX_VALUE, Integer.MAX_VALUE)).isFalse();
    }

    @Test
    void rejectsMalformedAndOversizedPhotosEvenWhenTheSignatureMatches() throws Exception {
        var tooWide = ThumbnailsTest.image(8193, 1, "png");
        var incomplete = new byte[] {(byte) 0x89, 80, 78, 71, 13, 10, 26, 10};
        for (var bytes : new byte[][] {tooWide, incomplete}) {
            var file = new MockMultipartFile("image", "side.png", "image/png", bytes);
            assertThatThrownBy(() -> SkinImages.read(file)).isInstanceOfSatisfying(AppException.class,
                    e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        }
    }

    @Test
    void alsoBoundsStoredImagesAtThumbnailTime() throws Exception {
        assertThat(Thumbnails.jpeg(ThumbnailsTest.image(8193, 1, "jpg"), 160)).isNull();
        assertThat(Thumbnails.jpeg(ThumbnailsTest.image(8192, 1, "jpg"), 160)).isNotEmpty();
    }
}
