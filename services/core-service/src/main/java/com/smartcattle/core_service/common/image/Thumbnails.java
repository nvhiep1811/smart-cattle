package com.smartcattle.core_service.common.image;

import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;

/**
 * A photo shrunk to a long edge (never blown up), as a JPEG: what a list or a pile of photos shows instead of the
 * whole picture. Null when the bytes are no picture ImageIO reads; the caller then serves the original.
 */
public final class Thumbnails {
    /** The long edges asked for: a list's thumbnail and a viewer's first look. */
    public static final java.util.Set<Integer> EDGES = java.util.Set.of(160, 480);
    private static final float QUALITY = 0.8f;

    private Thumbnails() { }

    public static byte[] jpeg(byte[] source, int longEdge) {
        try {
            BufferedImage picture = ImageIO.read(new ByteArrayInputStream(source));
            if (picture == null) return null;
            double scale = Math.min(1.0, (double) longEdge / Math.max(picture.getWidth(), picture.getHeight()));
            int width = Math.max(1, (int) Math.round(picture.getWidth() * scale));
            int height = Math.max(1, (int) Math.round(picture.getHeight() * scale));
            var shrunk = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            var g = shrunk.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, width, height);
            g.drawImage(picture, 0, 0, width, height, null);
            g.dispose();
            var writer = ImageIO.getImageWritersByFormatName("jpeg").next();
            var param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(QUALITY);
            var out = new ByteArrayOutputStream();
            try (var stream = ImageIO.createImageOutputStream(out)) {
                writer.setOutput(stream);
                writer.write(null, new IIOImage(shrunk, null, null), param);
            } finally {
                writer.dispose();
            }
            return out.toByteArray();
        } catch (IOException | RuntimeException unreadable) {
            return null;
        }
    }
}
