package com.smartcattle.core_service.integration.attachment;

import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.IntentRequest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.UploadResult;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentIntentService;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentProcessingService;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentReadinessService;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentRecoveryService;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentUploadService;
import com.smartcattle.core_service.config.properties.R2Properties;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.support.dto.SupportConversationDtos.Content;
import com.smartcattle.core_service.domain.support.service.SupportConversationService;
import com.smartcattle.core_service.integration.attachment.AttachmentObjectStorage;
import com.smartcattle.core_service.integration.attachment.AttachmentScanner;
import com.smartcattle.core_service.integration.attachment.ClamAvAttachmentScanner;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import javax.imageio.ImageIO;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** Real providers are never contacted by an ordinary mvn test. Do not inherit fake-storage cleanup. */
@EnabledIfSystemProperty(named = "attachments.live", matches = "true", disabledReason = "Explicit private-bucket/scanner live fixture opt-in required")
@SpringBootTest(properties = {"app.attachments.enabled=true", "app.attachments.worker.enabled=false",
        "app.attachments.storage-max-bytes=4294967296", "app.attachments.farm-storage-max-bytes=1073741824"})
@AutoConfigureMockMvc
@Import(AttachmentProviderIntegrationTest.LiveConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AttachmentProviderIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired AttachmentIntentService intents;
    @Autowired AttachmentUploadService uploads;
    @Autowired AttachmentProcessingService processing;
    @Autowired AttachmentRecoveryService recovery;
    @Autowired AttachmentReadinessService readiness;
    @Autowired SupportConversationService conversations;
    @Autowired LiveStorage storage;
    @Autowired TransactionTemplate transactions;
    @Autowired MockMvc mvc;
    @Autowired JwtService tokens;
    @Autowired R2Properties r2;
    private User actor;
    private UUID farm, parent;

    @DynamicPropertySource static void liveParser(DynamicPropertyRegistry properties) {
        properties.add("app.attachments.validator-classpath", () ->
                System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")));
    }

    @BeforeEach void fixture() {
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isEqualTo("smartcattle_test");
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class)).isEqualTo("attachment_a1_verify");
        storage.loseNextResponse.set(false);
        var report = readiness.snapshot();
        if (report.storage() == AttachmentReadinessService.Check.UNAVAILABLE) diagnoseStorage();
        assertThat(report.state()).as("Sanitized live readiness: %s", report)
                .isEqualTo(AttachmentReadinessService.State.DEPENDENCIES_READY);
        actor = users.saveAndFlush(User.builder().username("attachment_live_" + UUID.randomUUID())
                .email(UUID.randomUUID() + "@example.test").password("unused").build());
        farm = UUID.randomUUID(); parent = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,'attachment live fixture','ACTIVE')", farm);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FARM_OWNER','ACTIVE')",
                UUID.randomUUID(), farm, actor.getId());
        jdbc.update("INSERT INTO support_conversations(id,farm_id,opened_by) VALUES (?,?,?)", parent, farm, actor.getId());
    }

    private void diagnoseStorage() {
        storage.requireAvailable();
        // Read-only diagnostic: report HTTP status/code only, never exception text/configuration.
        try (var client = S3Client.builder().endpointOverride(r2.endpointUri()).region(Region.of("auto"))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(r2.accessKey(), r2.secretKey())))
                .forcePathStyle(true).overrideConfiguration(c -> c.apiCallTimeout(Duration.ofSeconds(5))
                        .apiCallAttemptTimeout(Duration.ofSeconds(5))).build()) {
            client.headBucket(HeadBucketRequest.builder().bucket("smartcattle-attachments").build());
        } catch (S3Exception denied) {
            throw new AssertionError("Live R2 HeadBucket HTTP status=" + denied.statusCode());
        } catch (RuntimeException unavailable) {
            throw new AssertionError("Live R2 HeadBucket transport/configuration unavailable");
        }
    }

    @Test void livePrivateUploadScanBindDownloadReplayAndCleanup() throws Exception {
        byte[] bytes = png(); UUID id = intent(bytes, "image/png");
        assertThat(upload(id, bytes, "image/png").replay()).isFalse();
        UUID attempt = attempt(id);
        assertThat(upload(id, bytes, "image/png").replay()).isTrue();
        assertThat(attempt(id)).isEqualTo(attempt);
        process(id); assertThat(state(id)).isEqualTo("READY");
        String key = UUID.randomUUID().toString();
        var first = asActor(() -> conversations.send(farm, parent, key, new Content(null, List.of(id))));
        var replay = asActor(() -> conversations.send(farm, parent, key, new Content(null, List.of(id))));
        assertThat(replay.id()).isEqualTo(first.id());
        assertThat(first.attachments()).extracting(file -> file.id()).containsExactly(id);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_messages WHERE conversation_id=?", Long.class, parent)).isEqualTo(1);
        var response = download(id);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getContentAsByteArray()).containsExactly(bytes);
    }

    @Test void liveMalwareFixtureCannotBind() throws Exception {
        byte[] bytes = malwarePdf(); UUID id = intent(bytes, "application/pdf");
        upload(id, bytes, "application/pdf");
        assertThat(processing.process(id, attempt(id), version(id))).isFalse();
        assertThat(state(id)).isEqualTo("REJECTED");
        assertThat(jdbc.queryForObject("SELECT io_reason FROM attachments WHERE id=?", String.class, id)).isEqualTo("MALWARE");
        assertThatThrownBy(() -> asActor(() -> conversations.send(farm, parent, UUID.randomUUID().toString(),
                new Content(null, List.of(id))))).isInstanceOf(RuntimeException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_messages WHERE conversation_id=?", Long.class, parent)).isZero();
        assertThat(download(id).getStatus()).isNotEqualTo(200);
    }

    @Test void lostPutResponseRecoversWithoutDuplicateObject() throws Exception {
        byte[] bytes = png(); UUID id = intent(bytes, "image/png"); storage.loseNextResponse.set(true);
        assertThatThrownBy(() -> upload(id, bytes, "image/png")).isInstanceOf(RuntimeException.class);
        UUID attempt = attempt(id);
        assertThat(storage.head(farm, id, attempt)).isPresent();
        jdbc.update("UPDATE attachment_upload_attempts SET lease_until=? WHERE attachment_id=?",
                Timestamp.from(Instant.now().minusSeconds(600)), id);
        recovery.runOnce(Instant.now());
        assertThat(state(id)).isEqualTo("QUARANTINED");
        assertThat(upload(id, bytes, "image/png").replay()).isTrue();
        assertThat(attempt(id)).isEqualTo(attempt);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attachment_upload_attempts WHERE attachment_id=?", Long.class, id)).isEqualTo(1);
        // Recovery verifies content, not writer closure. Only this fixture's completed PUT can attest closure.
        assertThat(jdbc.queryForObject("SELECT writer_closed_at IS NULL FROM attachment_upload_attempts WHERE attachment_id=?", Boolean.class, id)).isTrue();
        assertThat(jdbc.queryForObject("SELECT next_io_at>clock_timestamp() FROM attachments WHERE id=?", Boolean.class, id)).isTrue();
        jdbc.update("UPDATE attachments SET next_io_at=clock_timestamp()-interval '1 second' WHERE id=?", id);
        process(id);
        asActor(() -> conversations.send(farm, parent, UUID.randomUUID().toString(), new Content(null, List.of(id))));
        var response = download(id);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsByteArray()).containsExactly(bytes);
        assertThat(jdbc.queryForObject("SELECT writer_closed_at IS NULL FROM attachment_upload_attempts WHERE attachment_id=?", Boolean.class, id)).isTrue();
    }

    @Test void revocationBlocksNextDownload() throws Exception {
        byte[] bytes = png(); UUID id = intent(bytes, "image/png"); upload(id, bytes, "image/png"); process(id);
        asActor(() -> conversations.send(farm, parent, UUID.randomUUID().toString(), new Content(null, List.of(id))));
        assertThat(download(id).getStatus()).isEqualTo(200);
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?", farm, actor.getId());
        assertThat(download(id).getStatus()).isEqualTo(403);
    }

    private UUID intent(byte[] bytes, String type) {
        return asActor(() -> intents.create(caller(), UUID.randomUUID().toString(), new IntentRequest(
                Purpose.SUPPORT_CONVERSATION_MESSAGE, parent, null, type.equals("image/png") ? "fixture.png" : "fixture.pdf",
                type, bytes.length)).id());
    }
    private UploadResult upload(UUID id, byte[] bytes, String type) {
        return asActor(() -> uploads.upload(caller(), id, type, new ByteArrayInputStream(bytes)));
    }
    private void process(UUID id) { assertThat(processing.process(id, attempt(id), version(id))).isTrue(); }
    private UUID attempt(UUID id) { return jdbc.queryForObject("SELECT id FROM attachment_upload_attempts WHERE attachment_id=?", UUID.class, id); }
    private long version(UUID id) { return jdbc.queryForObject("SELECT version FROM attachments WHERE id=?", Long.class, id); }
    private String state(UUID id) { return jdbc.queryForObject("SELECT state FROM attachments WHERE id=?", String.class, id); }
    private Caller caller() { return new Caller(actor.getId(), farm, AccessChannel.TENANT); }
    private <T> T asActor(Supplier<T> operation) {
        var attributes = new ServletRequestAttributes(new MockHttpServletRequest());
        RequestContextHolder.setRequestAttributes(attributes);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor, null, List.of()));
        try { return operation.get(); }
        finally { SecurityContextHolder.clearContext(); attributes.requestCompleted(); RequestContextHolder.resetRequestAttributes(); }
    }
    private MockHttpServletResponse download(UUID id) throws Exception {
        return mvc.perform(get("/attachments/{id}/content", id).header("Authorization", "Bearer " + tokens.generateToken(actor))
                .header("X-Farm-Id", farm).with(request -> { request.setRemoteAddr("attachment_live_" + actor.getId()); return request; }))
                .andReturn().getResponse();
    }
    private byte[] png() throws IOException {
        var output = new ByteArrayOutputStream(); ImageIO.write(new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB), "png", output);
        return output.toByteArray();
    }
    private byte[] malwarePdf() throws IOException {
        // Harmless standard antivirus signature in a compressed page, not executable malware or user data.
        String signature = "X5O!P%@AP[4\\PZX54(P^)7CC)7}" + "$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*";
        var output = new ByteArrayOutputStream();
        try (var document = new PDDocument(); var input = new ByteArrayInputStream(signature.getBytes(StandardCharsets.US_ASCII))) {
            var page = new PDPage(); document.addPage(page); page.setContents(new PDStream(document, input, COSName.FLATE_DECODE));
            document.save(output);
        }
        return output.toByteArray();
    }

    @AfterEach void cleanup() {
        if (farm == null) return;
        // Remote failure retains ALL manifest/attempt/reservation evidence; never wipe DB first.
        var rows = jdbc.query("SELECT attachment_id,id FROM attachment_upload_attempts WHERE farm_id=?",
                (row, number) -> List.of(row.getObject(1, UUID.class), row.getObject(2, UUID.class)), farm);
        boolean confirmed = true;
        for (var row : rows) {
            boolean writerClosed = Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT writer_closed_at IS NOT NULL FROM attachment_upload_attempts WHERE id=?", Boolean.class, row.get(1)));
            if (!writerClosed && !storage.completedPuts.contains(row.get(1))) { confirmed = false; continue; }
            try { storage.delete(farm, row.get(0), row.get(1)); confirmed &= storage.head(farm, row.get(0), row.get(1)).isEmpty(); }
            catch (RuntimeException unavailable) { confirmed = false; }
        }
        assertThat(confirmed).as("Remote fixture cleanup unconfirmed; durable evidence retained for farm %s", farm).isTrue();
        transactions.executeWithoutResult(status -> {
            jdbc.update("DELETE FROM support_conversation_attachment_links WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM attachment_bindings WHERE farm_id=?", farm);
            long held = jdbc.queryForObject("SELECT coalesce(sum(reserved_bytes),0) FROM attachments WHERE farm_id=?", Long.class, farm);
            jdbc.update("UPDATE attachment_capacity SET reserved_bytes=reserved_bytes-? WHERE scope='GLOBAL'", held);
            jdbc.update("DELETE FROM attachment_command_receipts WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM attachment_upload_attempts WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM attachments WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM attachment_capacity WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM support_messages WHERE conversation_id=?", parent);
            jdbc.update("DELETE FROM support_conversations WHERE id=?", parent);
            jdbc.update("DELETE FROM farm_memberships WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM farms WHERE id=?", farm);
            users.deleteById(actor.getId());
        });
        rows.forEach(row -> storage.completedPuts.remove(row.get(1)));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attachments WHERE farm_id=?", Long.class, farm)).isZero();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class LiveConfiguration {
        @Bean(destroyMethod = "close") AttachmentScannerDockerBridge liveScannerBridge() throws IOException { return new AttachmentScannerDockerBridge(); }
        @Bean @Primary AttachmentScanner liveScanner(AttachmentScannerDockerBridge bridge) {
            return new ClamAvAttachmentScanner("127.0.0.1", bridge.port(), Duration.ofSeconds(30), Clock.systemUTC());
        }
        @Bean @Primary LiveStorage liveStorage(@Qualifier("attachmentObjectStorage") AttachmentObjectStorage actual) {
            return new LiveStorage(actual);
        }
    }
    static final class LiveStorage implements AttachmentObjectStorage {
        private final AttachmentObjectStorage actual;
        final AtomicBoolean loseNextResponse = new AtomicBoolean();
        final Set<UUID> completedPuts = ConcurrentHashMap.newKeySet();
        LiveStorage(AttachmentObjectStorage actual) { this.actual = actual; }
        @Override public void requireAvailable() { actual.requireAvailable(); }
        @Override public boolean probeAvailable() { return actual.probeAvailable(); }
        @Override public void put(UUID farm, UUID id, UUID attempt, Path file, String hash) {
            actual.put(farm, id, attempt, file, hash);
            completedPuts.add(attempt); // Local fixture evidence only; never manufacture production writer closure.
            if (loseNextResponse.compareAndSet(true, false)) throw new IllegalStateException("Fixture lost successful PUT response");
        }
        @Override public Optional<StoredObject> head(UUID farm, UUID id, UUID attempt) { return actual.head(farm, id, attempt); }
        @Override public InputStream open(UUID farm, UUID id, UUID attempt) { return actual.open(farm, id, attempt); }
        @Override public void delete(UUID farm, UUID id, UUID attempt) { actual.delete(farm, id, attempt); }
        // Spring owns the original adapter's lifecycle; do not close its client twice.
    }
}
