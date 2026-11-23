package com.smartcattle.core_service.common.image;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class ThumbnailsTest {

    static byte[] image(int width, int height, String format) throws IOException {
        var picture = new BufferedImage(width, height, format.equals("png") ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        var g = picture.createGraphics();
        g.setColor(new Color(150, 90, 40, format.equals("png") ? 120 : 255));
        g.fillRect(0, 0, width, height);
        g.dispose();
        var out = new ByteArrayOutputStream();
        ImageIO.write(picture, format, out);
        return out.toByteArray();
    }

    static BufferedImage read(byte[] bytes) throws IOException { return ImageIO.read(new ByteArrayInputStream(bytes)); }

    @Test
    void aPhotoIsShrunkToItsLongEdgeAsAJpeg() throws IOException {
        byte[] source = image(1024, 768, "jpg");
        byte[] thumb = Thumbnails.jpeg(source, 160);
        assertThat(thumb).isNotNull();
        assertThat(thumb[0] & 0xff).isEqualTo(0xff);
        assertThat(thumb[1] & 0xff).isEqualTo(0xd8);
        var shown = read(thumb);
        assertThat(shown.getWidth()).isEqualTo(160);
        assertThat(shown.getHeight()).isEqualTo(120);
        assertThat(thumb.length).isLessThan(source.length);
    }

    @Test
    void aSmallPhotoIsNeverBlownUp() throws IOException {
        var shown = read(Thumbnails.jpeg(image(100, 80, "jpg"), 480));
        assertThat(shown.getWidth()).isEqualTo(100);
        assertThat(shown.getHeight()).isEqualTo(80);
    }

    @Test
    void aTransparentPngComesOutAsAJpegOnWhite() throws IOException {
        var shown = read(Thumbnails.jpeg(image(400, 200, "png"), 160));
        assertThat(shown.getWidth()).isEqualTo(160);
        assertThat(shown.getHeight()).isEqualTo(80);
    }

    @Test
    void whatCannotBeReadAsAPictureGivesNothing() {
        assertThat(Thumbnails.jpeg(new byte[] {(byte) 0xff, (byte) 0xd8, (byte) 0xff, 1, 2, 3}, 160)).isNull();
    }

    @Test
    void theCacheKeepsTheMostRecentlyUsedWithinItsBytes() {
        var cache = new ThumbnailCache(10);
        cache.put("a", new byte[4]);
        cache.put("b", new byte[4]);
        assertThat(cache.get("a")).isNotNull();          // a is now the most recent
        cache.put("c", new byte[4]);                       // over 10 bytes: b, the least recent, goes
        assertThat(cache.get("b")).isNull();
        assertThat(cache.get("a")).isNotNull();
        assertThat(cache.get("c")).isNotNull();
        cache.put("huge", new byte[11]);                   // bigger than the whole cache: never kept
        assertThat(cache.get("huge")).isNull();
    }
}
