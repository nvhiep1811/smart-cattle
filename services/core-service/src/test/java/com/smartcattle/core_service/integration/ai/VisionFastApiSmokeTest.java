package com.smartcattle.core_service.integration.ai;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.*;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.*;

/** Explicit local integration check: starts only a dedicated loopback AI process. */
@EnabledIfSystemProperty(named = "vision.smoke.python", matches = ".+")
class VisionFastApiSmokeTest {
    @Test void realFastApiReturnsModelNotReadyThroughCoreAdapter() throws Exception {
        int port;
        try (var socket = new ServerSocket(0)) { port = socket.getLocalPort(); }
        var command = new ProcessBuilder(System.getProperty("vision.smoke.python"), "-m", "uvicorn",
            "vision_service.main:app", "--host", "127.0.0.1", "--port", Integer.toString(port));
        command.directory(Path.of("../vision-service").toAbsolutePath().normalize().toFile());
        command.environment().put("PYTHONPATH", "src");
        command.environment().put("AI_SERVICE_TOKEN", "smoke-test-only");
        command.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        command.redirectError(ProcessBuilder.Redirect.DISCARD);
        Process server = command.start();
        URI origin = URI.create("http://127.0.0.1:" + port);
        try (var healthClient = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(300)).build()) {
            long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
            boolean live = false;
            while (System.nanoTime() < deadline && server.isAlive()) {
                try {
                    live = healthClient.send(HttpRequest.newBuilder(origin.resolve("/health"))
                        .timeout(Duration.ofSeconds(1)).build(), HttpResponse.BodyHandlers.discarding()).statusCode() == 200;
                    if (live) break;
                } catch (IOException ignored) { /* Startup polling only. */ }
                Thread.sleep(100);
            }
            assertThat(live).as("Dedicated FastAPI process became live").isTrue();
            var properties = new VisionProperties(true, origin, "smoke-test-only", Duration.ofSeconds(1),
                Duration.ofSeconds(4), 1, 65536);
            var image = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
            var bytes = new ByteArrayOutputStream();
            ImageIO.write(image, "png", bytes);
            image.flush();
            try (var client = new HttpVisionClient(properties)) {
                assertThatThrownBy(() -> client.diagnose(bytes.toByteArray(), "image/png"))
                    .isInstanceOfSatisfying(VisionClientException.class, e ->
                        assertThat(e.reason()).isEqualTo(VisionClientException.Reason.MODEL_NOT_READY));
            }
        } finally {
            server.destroy();
            if (!server.waitFor(5, TimeUnit.SECONDS)) {
                server.destroyForcibly();
                assertThat(server.waitFor(5, TimeUnit.SECONDS)).isTrue();
            }
        }
    }
}
