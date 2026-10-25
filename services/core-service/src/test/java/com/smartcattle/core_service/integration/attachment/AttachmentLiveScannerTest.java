package com.smartcattle.core_service.integration.attachment;

import com.smartcattle.core_service.integration.attachment.AttachmentScanner;
import com.smartcattle.core_service.integration.attachment.ClamAvAttachmentScanner;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import javax.imageio.ImageIO;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.assertThat;

/** Real clamd capability/freshness evidence independent of R2 authorization. */
@EnabledIfSystemProperty(named = "attachments.live", matches = "true", disabledReason = "Explicit isolated live scanner opt-in required")
class AttachmentLiveScannerTest {
    @TempDir Path temp;

    @Test void realEngineCleanRequiresPdfDetectionAndDecompressionLimitProbes() throws Exception {
        Path file = temp.resolve("clean.png");
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", file.toFile());
        try (var bridge = new AttachmentScannerDockerBridge()) {
            assertThat(scanner(bridge, Clock.systemUTC()).scan(file, Files.size(file))).isEqualTo(AttachmentScanner.Result.CLEAN);
        }
    }

    @Test void realEngineDetectsCompressedPdfAntivirusTestSignature() throws Exception {
        String signature = "X5O!P%@AP[4\\PZX54(P^)7CC)7}" + "$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*";
        Path file = temp.resolve("antivirus-test.pdf");
        try (var document = new PDDocument(); var input = new ByteArrayInputStream(signature.getBytes(StandardCharsets.US_ASCII))) {
            var page = new PDPage(); document.addPage(page); page.setContents(new PDStream(document, input, COSName.FLATE_DECODE));
            document.save(file.toFile());
        }
        try (var bridge = new AttachmentScannerDockerBridge()) {
            assertThat(scanner(bridge, Clock.systemUTC()).scan(file, Files.size(file))).isEqualTo(AttachmentScanner.Result.MALWARE);
        }
    }

    @Test void staleSignatureClockFailsClosedAgainstTheSameRealDaemon() throws Exception {
        Path file = temp.resolve("clean.png");
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", file.toFile());
        try (var bridge = new AttachmentScannerDockerBridge()) {
            assertThat(scanner(bridge, Clock.systemUTC()).scan(file, Files.size(file))).isEqualTo(AttachmentScanner.Result.CLEAN);
            Clock future = Clock.fixed(Instant.now().plus(Duration.ofDays(2)), ZoneOffset.UTC);
            assertThat(scanner(bridge, future).scan(file, Files.size(file))).isEqualTo(AttachmentScanner.Result.UNAVAILABLE);
        }
    }

    private ClamAvAttachmentScanner scanner(AttachmentScannerDockerBridge bridge, Clock clock) {
        return new ClamAvAttachmentScanner("127.0.0.1", bridge.port(), Duration.ofSeconds(30), clock);
    }
}
