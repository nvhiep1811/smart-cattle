package com.smartcattle.core_service.integration.attachment;

import com.smartcattle.core_service.testsupport.attachment.TicketAttachmentFixture;

import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.IntentRequest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Actual shipped dev/prod nginx locations + current native Core. Storage/parser/scanner use existing doubles. */
@EnabledIfSystemProperty(named = "attachments.gateway.live", matches = "true", disabledReason = "Explicit task-owned gateway fixture opt-in required")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1", "server.servlet.context-path=/api/v1", "app.attachments.enabled=true",
        "app.attachments.storage-max-bytes=4294967296", "app.attachments.farm-storage-max-bytes=1073741824"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AttachmentGatewayIntegrationTest extends TicketAttachmentFixture {
    @TempDir Path gatewayFiles;
    @Value("${local.server.port}") int corePort;
    private String container;
    private URI origin;
    private static final String WEB = "http://localhost:5173";

    @BeforeEach void assertDedicatedDatabase() {
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isEqualTo("smartcattle_test");
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class)).isEqualTo("attachment_a1_verify");
    }

    @Test void actualDevAndProdGatewayRejectOversizedBodiesAndForwardCors() throws Exception {
        for (String source : List.of("nginx.conf", "nginx.prod.conf")) {
            try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
                startGateway(source, client);
                var tooLarge = request("/attachments/uploads").header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(" ".repeat(16_385))).build();
                assertThat(client.send(tooLarge, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(413);
                var rawTooLarge = request("/attachments/" + UUID.randomUUID() + "/content").header("Content-Type", "application/pdf")
                        .PUT(HttpRequest.BodyPublishers.ofByteArray(new byte[10 * 1024 * 1024 + 1])).build();
                assertThat(client.send(rawTooLarge, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(413);
                var options = request("/attachments/uploads").header("Origin", WEB)
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "authorization,x-farm-id,idempotency-key,content-type")
                        .method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build();
                var allowed = client.send(options, HttpResponse.BodyHandlers.discarding());
                assertThat(allowed.statusCode()).isEqualTo(200);
                assertThat(allowed.headers().firstValue("Access-Control-Allow-Origin")).contains(WEB);
                var forbidden = request("/attachments/uploads").header("Origin", "https://untrusted.example")
                        .header("Access-Control-Request-Method", "POST").method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build();
                assertThat(client.send(forbidden, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(403);
            } finally { stopGateway(); }
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attachments WHERE farm_id=?", Long.class, farm)).isZero();
    }

    @Test void actualGatewayTransfersBinaryThenRejectsRevokedMembership() throws Exception {
        var bytes = new ByteArrayOutputStream(); ImageIO.write(new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB), "png", bytes);
        byte[] png = bytes.toByteArray();
        UUID id = asActor(() -> intents.create(caller(), UUID.randomUUID().toString(), new IntentRequest(
                Purpose.SUPPORT_CONVERSATION_MESSAGE, parent, null, "fixture.png", "image/png", png.length)).id());
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            startGateway("nginx.conf", client);
            var upload = authenticated("/attachments/" + id + "/content").header("Content-Type", "image/png")
                    .PUT(HttpRequest.BodyPublishers.ofByteArray(png)).build();
            assertThat(client.send(upload, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(202);
            assertThat(client.send(upload, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(200);
            assertThat(processing.process(id, attempt(id), jdbc.queryForObject("SELECT version FROM attachments WHERE id=?", Long.class, id))).isTrue();
            assertThat(send(actor, parent, "gateway-bind", null, List.of(id)).getResponse().getStatus()).isEqualTo(201);
            var download = authenticated("/attachments/" + id + "/content").header("Origin", WEB).GET().build();
            var response = client.send(download, HttpResponse.BodyHandlers.ofByteArray());
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).containsExactly(png);
            assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
            assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).contains(WEB);
            assertThat(response.headers().firstValue("Access-Control-Expose-Headers").orElse("")).contains("Content-Disposition");
            jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?", farm, actor.getId());
            assertThat(client.send(download, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(403);
        }
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(origin.resolve("/api/v1" + path)).timeout(Duration.ofSeconds(20));
    }
    private HttpRequest.Builder authenticated(String path) {
        return request(path).header("Authorization", "Bearer " + tokens.generateToken(actor)).header("X-Farm-Id", farm.toString());
    }
    private void startGateway(String name, HttpClient client) throws Exception {
        String source = Files.readString(Path.of("../../infrastructure/nginx", name));
        // Only test upstreams differ; keep the complete shipped locations/security/body policies unchanged.
        source = source.replaceAll("(?s)upstream core_service \\{.*?\\}",
                "upstream core_service { server host.docker.internal:" + corePort + "; }")
                .replaceAll("(?s)upstream vision_service \\{.*?\\}", "upstream vision_service { server 127.0.0.1:9; }");
        Path config = gatewayFiles.resolve(UUID.randomUUID() + ".conf"); Files.writeString(config, source);
        container = "smartcattle-attachment-gateway-test-" + UUID.randomUUID();
        docker(List.of("run", "--detach", "--rm", "--init", "--name", container, "--memory", "128m", "--cpus", "1",
                "--pids-limit", "64", "--security-opt", "no-new-privileges:true", "--publish", "127.0.0.1::80",
                "--mount", "type=bind,source=" + config.toAbsolutePath() + ",target=/etc/nginx/nginx.conf,readonly",
                "nginx:1.30.9-alpine3.24"));
        String mapping = docker(List.of("port", container, "80/tcp")).strip();
        assertThat(mapping).matches("127\\.0\\.0\\.1:[0-9]+"); origin = URI.create("http://" + mapping);
        await().atMost(Duration.ofSeconds(20)).ignoreExceptions().until(() ->
                client.send(request("/actuator/health/liveness").GET().build(), HttpResponse.BodyHandlers.discarding()).statusCode() == 200);
    }
    private String docker(List<String> arguments) throws IOException, InterruptedException {
        var command = new ArrayList<String>(); command.add("docker"); command.addAll(arguments);
        var builder = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment().keySet().removeIf(key -> key.startsWith("R2_") || key.startsWith("SPRING_")
                || key.contains("PASSWORD") || key.contains("SECRET") || key.contains("TOKEN") || key.contains("API_KEY"));
        Process process = builder.start();
        try {
            if (!process.waitFor(25, TimeUnit.SECONDS)) throw new IOException("Owned gateway Docker command timed out");
            if (process.exitValue() != 0) throw new IOException("Owned gateway Docker command failed");
            return new String(process.getInputStream().readNBytes(4096), StandardCharsets.UTF_8);
        } finally { process.destroyForcibly(); process.waitFor(5, TimeUnit.SECONDS); }
    }
    @AfterEach void stopGateway() throws Exception {
        if (container == null) return;
        String owned = container; container = null;
        docker(List.of("stop", "--time", "5", owned)); // --rm removes only this exact task-owned container.
    }
}
