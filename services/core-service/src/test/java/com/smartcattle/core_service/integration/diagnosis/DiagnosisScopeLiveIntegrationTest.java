package com.smartcattle.core_service.integration.diagnosis;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Readiness;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageStorage;
import com.smartcattle.core_service.integration.ai.HttpVisionClient;
import com.smartcattle.core_service.integration.ai.VisionProperties;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

/** Opt-in: real authenticated Core/SQL and HTTP AI; storage is the only external fixture. */
@EnabledIfSystemProperty(named = "vision.scope.live", matches = "true")
@SpringBootTest(properties = {"app.subscription.entitlements.mode=ENFORCE",
    "app.payos.enabled=false", "app.email.outbox.delivery-enabled=false"})
@AutoConfigureMockMvc
@Import(AiMeteredAgentHttpTestDatabase.Readiness.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DiagnosisScopeLiveIntegrationTest extends DiagnosisAssessmentTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void isolatedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Test void authenticatedPreviewUsesRealGateAndReplaysWithoutProviderOrQuotaDuplication() throws Exception {
        String token = System.getenv("SCOPE_LIVE_SERVICE_TOKEN");
        assertThat(token != null && !token.isBlank()).as("Local AI token configured without logging it").isTrue();
        Path accepted = Path.of(System.getenv("SCOPE_LIVE_ACCEPTED_IMAGE"));
        Path rejected = Path.of(System.getenv("SCOPE_LIVE_REJECTED_IMAGE"));
        Path uncertain = Path.of(System.getenv("SCOPE_LIVE_UNCERTAIN_IMAGE"));
        for (Path path : List.of(accepted, rejected, uncertain)) {
            assertThat(path.toAbsolutePath().normalize().toString().replace('\\', '/'))
                .contains("/tmp/vision-scope-recovery-development-20261008/vision_scope_gate/");
            assertThat(Files.isRegularFile(path)).isTrue();
        }
        AtomicInteger dispatches = new AtomicInteger();
        AtomicInteger uploads = new AtomicInteger();
        var properties = new VisionProperties(true, URI.create("http://127.0.0.1:8000"), token,
            Duration.ofSeconds(1), Duration.ofSeconds(10), 1, 65536, true);
        try (var real = new HttpVisionClient(properties)) {
            // Keep the shared fixture, but every dispatch executes the real transport/decoder.
            when(vision.diagnose(any(), anyString())).thenAnswer(invocation -> {
                dispatches.incrementAndGet();
                return real.diagnose(invocation.getArgument(0), invocation.getArgument(1));
            });
            when(storage.putTemporary(anyString(), any(), anyString())).thenAnswer(invocation -> {
                uploads.incrementAndGet();
                byte[] bytes = invocation.getArgument(1);
                return new DiagnosisImageStorage.StoredImage(invocation.getArgument(0), invocation.getArgument(2), bytes.length);
            });
            String acceptedKey = key();
            JsonNode first = livePreview(accepted, acceptedKey, 201).path("data");
            assertThat(first.at("/result/inputAssessment/status").asString()).isEqualTo("ACCEPTED");
            assertThat(first.at("/result/modelVersion").asString()).isEqualTo("1.1.0-candidate");
            assertThat(livePreview(accepted, acceptedKey, 201).path("data")).isEqualTo(first);
            assertThat(dispatches.get()).isEqualTo(1);
            assertThat(uploads.get()).isEqualTo(1);
            for (Path path : List.of(rejected, uncertain)) {
                String requestKey = key();
                String reason = path.equals(rejected) ? "IMAGE_OUT_OF_SCOPE" : "IMAGE_SCOPE_UNCERTAIN";
                for (int retry = 0; retry < 2; retry++) {
                    JsonNode response = livePreview(path, requestKey, 422);
                    assertThat(response.path("code").asString()).isEqualTo(reason);
                    assertThat(response.path("data").isNull()).isTrue();
                }
            }
            assertThat(dispatches.get()).isEqualTo(3);
            assertThat(uploads.get()).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT coalesce(sum(used),0) FROM farm_ai_usage_buckets WHERE farm_id=? AND meter='VISION'",
                Long.class, actor.farm())).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT coalesce(sum(reserved),0) FROM farm_ai_usage_buckets WHERE farm_id=? AND meter='VISION'",
                Long.class, actor.farm())).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM diagnosis_previews WHERE farm_id=?", Long.class, actor.farm())).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM diagnosis_records WHERE farm_id=?", Long.class, actor.farm())).isZero();
        }
    }

    private JsonNode livePreview(Path path, String requestKey, int expectedStatus) throws Exception {
        return call(as(multipart("/diagnoses/preview")
            .file(new MockMultipartFile("image", path.getFileName().toString(), "image/jpeg", Files.readAllBytes(path)))
            .param("cattleId", cow.toString()).header("Idempotency-Key", requestKey), actor), null, expectedStatus);
    }
}
