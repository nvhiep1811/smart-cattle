package com.smartcattle.core_service.domain.attachment.internal;

import com.smartcattle.core_service.config.properties.AttachmentProperties;
import com.smartcattle.core_service.integration.attachment.AttachmentObjectStorage;
import com.smartcattle.core_service.integration.attachment.AttachmentScanner;
import com.smartcattle.core_service.integration.attachment.AttachmentValidation;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.concurrent.Semaphore;
import javax.imageio.ImageIO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Operational checks are deliberately separate from text-chat/application health. */
@Service
public class AttachmentReadinessService {
    public enum State { DISABLED, BUSY, UNAVAILABLE, DEPENDENCIES_READY }
    public enum Check { NOT_CHECKED, AVAILABLE, UNAVAILABLE }
    public record Report(State state, Check storage, Check parser, Check scanner,
            String privateAccess, Instant checkedAt) {}
    private final AttachmentProperties properties;
    private final AttachmentObjectStorage storage;
    private final AttachmentValidation validation;
    private final AttachmentScanner scanner;
    private final Path spool;
    private final Semaphore slot = new Semaphore(1);

    public AttachmentReadinessService(AttachmentProperties properties, AttachmentObjectStorage storage,
            AttachmentValidation validation, AttachmentScanner scanner,
            @Value("${app.attachments.spool-dir:}") String spoolDir) {
        this.properties = properties;
        this.storage = storage;
        this.validation = validation;
        this.scanner = scanner;
        this.spool = Path.of(spoolDir.isBlank() ? System.getProperty("java.io.tmpdir") : spoolDir).toAbsolutePath().normalize();
    }

    public Report snapshot() {
        if (!properties.enabled()) return report(State.DISABLED, Check.NOT_CHECKED, Check.NOT_CHECKED, Check.NOT_CHECKED);
        if (!slot.tryAcquire()) return report(State.BUSY, Check.NOT_CHECKED, Check.NOT_CHECKED, Check.NOT_CHECKED);
        State state = State.UNAVAILABLE;
        Check storageCheck = Check.UNAVAILABLE, parserCheck = Check.NOT_CHECKED, scannerCheck = Check.NOT_CHECKED;
        Path probe = null;
        try {
            storage.requireAvailable();
            if (storage.probeAvailable()) {
                storageCheck = Check.AVAILABLE;
                parserCheck = Check.UNAVAILABLE;
                Files.createDirectories(spool);
                if (!Files.isDirectory(spool, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid spool");
                probe = Files.createTempFile(spool, "attachment-readiness-", ".png");
                if (!ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png", probe.toFile()))
                    throw new IOException("PNG writer unavailable");
                long bytes = Files.size(probe);
                var parsed = validation.validate(probe, "image/png", bytes);
                if (parsed != null && parsed.outcome() == AttachmentValidation.Outcome.VALID
                        && "image/png".equals(parsed.mediaType())) {
                    parserCheck = Check.AVAILABLE;
                    scannerCheck = Check.UNAVAILABLE;
                    if (scanner.scan(probe, bytes) == AttachmentScanner.Result.CLEAN) {
                        scannerCheck = Check.AVAILABLE;
                        state = State.DEPENDENCIES_READY;
                    }
                }
            }
        } catch (IOException | RuntimeException unavailable) {
            // The report deliberately contains no endpoint, key, file path or provider exception.
            state = State.UNAVAILABLE;
        } finally {
            try {
                if (probe != null) Files.deleteIfExists(probe);
            } catch (IOException | RuntimeException cleanupFailure) {
                state = State.UNAVAILABLE;
            } finally {
                slot.release();
            }
        }
        return report(state, storageCheck, parserCheck, scannerCheck);
    }

    private Report report(State state, Check storageCheck, Check parserCheck, Check scannerCheck) {
        return new Report(state, storageCheck, parserCheck, scannerCheck,
                "REQUIRES_OPERATOR_VERIFICATION", Instant.now());
    }
}
