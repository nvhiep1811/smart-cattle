package com.smartcattle.core_service.domain.operations.shared;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.image.ThumbnailCache;
import com.smartcattle.core_service.common.image.Thumbnails;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageStorage;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisStorageException;
import com.smartcattle.core_service.domain.diagnosis.cleanup.DiagnosisImageCleanupRepository;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

/**
 * The skin photos of a cow's set (intake and readings) in the diagnosis image store: read from an upload (PNG or JPEG,
 * 5 MB at most, its bytes what it says), written to a temporary key and copied to the photo's own permanent key, the
 * temporary copy queued for deletion; served whole or as a thumbnail of a known edge, kept in memory by its stored
 * object. Callers check who may see a photo before serving it.
 */
@Component
@RequiredArgsConstructor
public class SkinImages {
    public static final long IMAGE_BYTES = 5L * 1024 * 1024;
    private static final byte[] PNG = {(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
    private final DiagnosisImageStorage storage;
    private final DiagnosisImageCleanupRepository cleanup;
    private final ThumbnailCache thumbnails;

    /** An uploaded image as sent and checked. */
    public record Upload(byte[] bytes, String mediaType, String digest) {
        public String extension() { return "image/jpeg".equals(mediaType) ? ".jpg" : ".png"; }
    }

    public static Upload read(MultipartFile image) {
        String mediaType = image == null ? null : image.getContentType();
        if (image == null || image.isEmpty() || image.getSize() > IMAGE_BYTES)
            throw invalid("Image is required and exceeds the allowed size");
        if (!("image/png".equals(mediaType) || "image/jpeg".equals(mediaType))) throw invalid("Only PNG and JPEG images are supported");
        try (var input = image.getInputStream()) {
            byte[] bytes = input.readNBytes((int) IMAGE_BYTES + 1);
            if (bytes.length > IMAGE_BYTES || bytes.length != image.getSize()) throw invalid("Invalid image size");
            boolean png = bytes.length >= PNG.length && Arrays.equals(Arrays.copyOf(bytes, PNG.length), PNG);
            boolean jpeg = bytes.length >= 3 && (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xd8 && (bytes[2] & 0xff) == 0xff;
            if ("image/png".equals(mediaType) ? !png : !jpeg) throw invalid("Image content does not match its media type");
            if (!Thumbnails.readable(bytes)) throw invalid("Image cannot be read or exceeds the allowed dimensions");
            return new Upload(bytes, mediaType, sha256(bytes));
        } catch (IOException e) {
            throw invalid("Image could not be read");
        }
    }

    public static String temporaryKey(UUID farm, UUID id, Upload upload) {
        return "farms/" + farm + "/diagnosis-previews/" + id + "/" + upload.digest() + upload.extension();
    }

    public static String permanentKey(UUID farm, UUID id, Upload upload) {
        return "farms/" + farm + "/diagnoses/" + id + "/" + upload.digest() + upload.extension();
    }

    public void putTemporary(String key, Upload upload) {
        storage.putTemporary(key, upload.bytes(), upload.mediaType());
    }

    /** The temporary copy made permanent at the photo's key; the temporary one is queued for deletion. */
    public void keep(String temporaryKey, String permanentKey) {
        promote(temporaryKey, permanentKey);
        forgetTemporary(temporaryKey);
    }

    /** The temporary copy copied to the photo's permanent key, the temporary one left for the caller to forget. */
    public void promote(String temporaryKey, String permanentKey) {
        storage.promoteTemporary(temporaryKey, permanentKey);
    }

    /** The permanent key of a photo kept at a temporary key (same photo, same digest). */
    public static String permanentOf(String temporaryKey) {
        return temporaryKey.replaceFirst("/diagnosis-previews/", "/diagnoses/");
    }

    /** Queues a temporary copy for deletion (the cleanup worker retries until it is gone). */
    public void forgetTemporary(String temporaryKey) {
        cleanup.enqueueAfterSuccessfulSave(temporaryKey, Instant.now());
    }

    public void deletePermanent(String key) {
        storage.deletePermanent(key);
    }

    /** The photo kept at its permanent key (named by the photo's id), whole or shrunk to an edge (Thumbnails.EDGES). */
    public void serve(UUID farm, UUID id, String objectKey, Integer edge, HttpServletResponse response) throws IOException {
        if (edge != null && !Thumbnails.EDGES.contains(edge)) throw invalid("Thumbnail edge is 160 or 480");
        try {
            if (edge != null) {
                String key = objectKey + "@" + edge;
                byte[] body = thumbnails.get(key);
                String type = "image/jpeg";
                if (body == null) {
                    try (var opened = storage.openPermanent(farm, id, objectKey, Duration.ofSeconds(25))) {
                        if (opened.size() <= 0 || opened.size() > IMAGE_BYTES) throw invalid("Invalid image size");
                        byte[] whole = opened.stream().readNBytes((int) opened.size() + 1);
                        if (whole.length != opened.size()) throw invalid("Invalid image size");
                        body = Thumbnails.jpeg(whole, edge);
                        if (body != null) thumbnails.put(key, body);
                        else { body = whole; type = opened.mediaType(); }
                    }
                }
                response.setContentType(type);
                response.setHeader("Cache-Control", "private, max-age=300");
                response.setContentLengthLong(body.length);
                response.getOutputStream().write(body);
                return;
            }
            try (var opened = storage.openPermanent(farm, id, objectKey, Duration.ofSeconds(25))) {
                response.setContentType(opened.mediaType());
                response.setHeader("Cache-Control", "private, max-age=300");
                response.setContentLengthLong(opened.size());
                opened.stream().transferTo(response.getOutputStream());
            }
        } catch (DiagnosisStorageException e) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Image storage is temporarily unavailable");
        }
    }

    private static String sha256(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private static AppException invalid(String message) { return new AppException(ErrorCode.INVALID_INPUT, message); }
}
