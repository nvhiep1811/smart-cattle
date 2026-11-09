package com.smartcattle.core_service.integration.attachment;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentDownloadService;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.testsupport.attachment.TicketAttachmentFixture;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;

/** Exercises real BOUND-message ACLs with an in-memory, deliberately blocked storage provider. */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AttachmentDownloadRevocationIntegrationTest extends TicketAttachmentFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @Autowired AttachmentDownloadService downloads;

    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void dropSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @ParameterizedTest
    @CsvSource({"membership,open", "user,open", "farm,open", "tenant-platform-role,open", "admin-role,open",
            "token,open", "resource,open", "media-type,open", "attempt,open", "membership,read", "token,read"})
    void changeDuringStorageIoDeniesBeforeBinaryHeadersOrBytes(String change, String stage) throws Exception {
        UUID id = boundOpening();
        User reader = change.equals("admin-role") ? admin : actor;
        Caller selected = new Caller(reader.getId(), reader == admin ? null : farm,
                reader == admin ? AccessChannel.ADMIN : AccessChannel.TENANT);
        byte[] bytes = storage.objects.get(attempt(id));
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var closed = new AtomicBoolean();
        storage.readFactory = () -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            if (stage.equals("open")) waitForRelease(entered, release);
            return new ByteArrayInputStream(bytes) {
                @Override public synchronized int read(byte[] target, int offset, int length) {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    if (stage.equals("read")) waitForRelease(entered, release);
                    return super.read(target, offset, length);
                }
                @Override public void close() { closed.set(true); }
            };
        };
        var response = new MockHttpServletResponse();
        response.setHeader("Access-Control-Allow-Origin", "https://ui.example.test");
        var executor = Executors.newSingleThreadExecutor();
        try {
            var result = executor.submit(() -> asUser(reader, () -> {
                try { downloads.download(selected, id, response); return null; }
                catch (AppException denied) { return denied.getErrorCode(); }
                catch (IOException unavailable) { throw new UncheckedIOException(unavailable); }
            }));
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            switch (change) {
                case "membership" -> jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?", farm, reader.getId());
                case "user" -> jdbc.update("UPDATE users SET enabled=false WHERE id=?", reader.getId());
                case "farm" -> jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", farm);
                case "tenant-platform-role" -> jdbc.update("UPDATE users SET platform_role='SUPER_ADMIN' WHERE id=?", reader.getId());
                case "admin-role" -> jdbc.update("UPDATE users SET platform_role=NULL WHERE id=?", reader.getId());
                case "token" -> jdbc.update("UPDATE users SET token_version=token_version+1 WHERE id=?", reader.getId());
                case "resource" -> jdbc.update("DELETE FROM support_ticket_attachment_links WHERE farm_id=? AND attachment_id=?", farm, id);
                case "media-type" -> jdbc.update("UPDATE attachments SET verified_media_type='image/jpeg' WHERE id=?", id);
                case "attempt" -> jdbc.update("UPDATE attachment_upload_attempts SET id=? WHERE attachment_id=? AND farm_id=?",
                        UUID.randomUUID(), id, farm);
                default -> throw new IllegalArgumentException("Unknown revocation fixture");
            }
            release.countDown();
            assertThat(result.get(15, TimeUnit.SECONDS)).isEqualTo(change.equals("resource")
                    ? ErrorCode.RESOURCE_NOT_FOUND : ErrorCode.FORBIDDEN);
            assertThat(response.getContentAsByteArray()).isEmpty();
            assertThat(response.getContentType()).isNull();
            assertThat(response.getHeader("Content-Disposition")).isNull();
            assertThat(response.getHeader("Content-Length")).isNull();
            assertThat(response.getHeader("Access-Control-Allow-Origin")).isEqualTo("https://ui.example.test");
            assertThat(closed).isTrue();
            assertThat(redis.opsForZSet().size("attachment:download:" + reader.getId())).isIn(null, 0L);
        } finally {
            release.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
            storage.readFactory = null;
        }
    }

    @Test void unchangedCurrentGrantStreamsVerifiedContentAndReleasesPermit() throws Exception {
        UUID id = boundOpening();
        byte[] expected = storage.objects.get(attempt(id));
        var response = new MockHttpServletResponse();
        asActor(() -> {
            try { downloads.download(caller(), id, response); }
            catch (IOException unavailable) { throw new UncheckedIOException(unavailable); }
            return null;
        });
        assertThat(response.getContentAsByteArray()).containsExactly(expected);
        assertThat(response.getContentType()).isEqualTo("image/png");
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(redis.opsForZSet().size("attachment:download:" + actor.getId())).isIn(null, 0L);
    }

    private UUID boundOpening() throws Exception {
        UUID draft = draft(Purpose.SUPPORT_TICKET_CREATE);
        UUID id = ready(Purpose.SUPPORT_TICKET_CREATE, null, draft);
        assertThat(createTicket(UUID.randomUUID().toString(), "Help", draft, List.of(id)).getResponse().getStatus()).isEqualTo(201);
        return id;
    }

    private static void waitForRelease(CountDownLatch entered, CountDownLatch release) {
        entered.countDown();
        try { assertThat(release.await(15, TimeUnit.SECONDS)).isTrue(); }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted storage fixture", interrupted);
        }
    }
}
