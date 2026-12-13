package com.smartcattle.core_service.common.image;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.concurrent.Semaphore;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.stream.MemoryCacheImageInputStream;

/**
 * A photo shrunk to a long edge (never blown up), as a JPEG: what a list or a pile of photos shows instead of the
 * whole picture. Null when the bytes are no picture ImageIO reads; the caller then serves the original.
 */
public final class Thumbnails {
    /** The long edges asked for: a list's thumbnail and a viewer's first look. */
    public static final java.util.Set<Integer> EDGES = java.util.Set.of(160, 480);
    private static final float QUALITY = 0.8f;
    private static final int MAX_BYTES = 10 * 1024 * 1024;
    private static final int MAX_SIDE = 8192;
    private static final long MAX_PIXELS = 20_000_000;
    private static final Semaphore DECODERS = new Semaphore(2);

    private Thumbnails() { }

    /** Verify a real image, not just a file signature, without allocating a full-size raster. */
    public static boolean readable(byte[] source) {
        return decode(source, 160) != null;
    }

    static boolean allowedDimensions(int width, int height) {
        return width > 0 && height > 0 && width <= MAX_SIDE && height <= MAX_SIDE && (long) width * height <= MAX_PIXELS;
    }

    private static BufferedImage decode(byte[] source, int edge) {
        if (source == null || source.length == 0 || source.length > MAX_BYTES || !EDGES.contains(edge)) return null;
        if (!DECODERS.tryAcquire()) throw new AppException(ErrorCode.TOO_MANY_REQUESTS);
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(source))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) return null;
            var reader = readers.next();
            try {
                String format = reader.getFormatName();
                if (!"JPEG".equalsIgnoreCase(format) && !"PNG".equalsIgnoreCase(format)) return null;
                reader.setInput(input, true, true);
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (!allowedDimensions(width, height)) return null;
                var params = reader.getDefaultReadParam();
                // Keep at most two samples per output pixel on each axis.
                int stride = Math.ceilDiv(Math.max(width, height), 2 * edge);
                params.setSourceSubsampling(stride, stride, 0, 0);
                return reader.read(0, params);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException unreadable) {
            return null;
        } finally {
            DECODERS.release();
        }
    }

    public static byte[] jpeg(byte[] source, int longEdge) {
        BufferedImage picture = decode(source, longEdge);
        if (picture == null) return null;
        try {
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
