package com.smartcattle.core_service.integration.attachment;

import com.smartcattle.core_service.testsupport.attachment.AttachmentStorageFixture;

import com.smartcattle.core_service.common.exception.AppException;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.IOException;
import java.time.Duration;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentRecoveryService;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

class AttachmentRecoveryIntegrationTest extends AttachmentStorageFixture {
    @Test void putSucceedsFinalizeAndDeleteFailStillHasManifest() {
        UUID id = intent(3);
        failDb("attachments", "UPDATE", "NEW.state='QUARANTINED'");
        assertThatThrownBy(() -> upload(id)).isInstanceOf(RuntimeException.class);
        assertThat(storage.puts.get()).isEqualTo(1);
        assertThat(attempt(id)).isNotNull(); assertThat(reserved(id)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT writer_closed_at IS NOT NULL FROM attachment_upload_attempts WHERE attachment_id=?",Boolean.class,id)).isTrue();
        dropFailure();
        asActor(() -> intents.cancel(caller(), id));
        storage.failDelete = true; expireWriter(id);
        recovery.runOnce(Instant.now());
        assertThat(state(id)).isEqualTo("DELETE_PENDING");
        assertThat(reserved(id)).isEqualTo(3);
    }
    @Test void absentHeadWithUnknownWriterKeepsReservation() {
        UUID id = intent(3);
        storage.beforePut = () -> { throw new IllegalStateException("Lost connection before any known outcome"); };
        assertThatThrownBy(() -> upload(id)).isInstanceOf(RuntimeException.class);
        expireWriter(id); asActor(() -> intents.cancel(caller(), id));
        recovery.runOnce(Instant.now());
        assertThat(state(id)).isEqualTo("DELETE_PENDING"); assertThat(reserved(id)).isEqualTo(3);
        assertThat(storage.deletes.get()).isZero();
        assertThatThrownBy(() -> upload(id)).isInstanceOf(AppException.class);
    }
    @Test void expiredLeaseDoesNotPermitSecondWriter() throws Exception {
        UUID id = intent(3);
        CountDownLatch entered = new CountDownLatch(1), finish = new CountDownLatch(1);
        storage.beforePut = () -> {
            entered.countDown();
            try { if (!finish.await(20, TimeUnit.SECONDS)) throw new AssertionError("No release"); }
            catch (InterruptedException exception) { Thread.currentThread().interrupt(); throw new AssertionError(exception); }
        };
        var executor = Executors.newSingleThreadExecutor();
        try {
            var pending = executor.submit(() -> upload(id));
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue(); expireWriter(id);
            recovery.runOnce(Instant.now());
            assertThatThrownBy(() -> upload(id)).isInstanceOf(AppException.class);
            assertThat(reserved(id)).isEqualTo(3);
            finish.countDown(); pending.get(20, TimeUnit.SECONDS);
            assertThat(storage.puts.get()).isEqualTo(1);
        } finally { finish.countDown(); executor.shutdownNow(); assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue(); }
    }
    @Test void latePutCannotEscapeCleanup() throws Exception {
        UUID id = intent(3);
        CountDownLatch entered = new CountDownLatch(1), finish = new CountDownLatch(1);
        storage.beforePut = () -> {
            entered.countDown();
            try { if (!finish.await(20, TimeUnit.SECONDS)) throw new AssertionError("No release"); }
            catch (InterruptedException exception) { Thread.currentThread().interrupt(); throw new AssertionError(exception); }
        };
        var executor = Executors.newSingleThreadExecutor();
        try {
            var pending = executor.submit(() -> upload(id));
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            asActor(() -> intents.cancel(caller(), id)); expireWriter(id);
            recovery.runOnce(Instant.now());
            assertThat(reserved(id)).isEqualTo(3); assertThat(storage.deletes.get()).isZero();
            finish.countDown(); pending.get(20, TimeUnit.SECONDS);
            recovery.runOnce(Instant.now().plusSeconds(3601));
            assertThat(state(id)).isEqualTo("DELETED"); assertThat(reserved(id)).isZero();
            assertThat(storage.objects).isEmpty();
            assertThatThrownBy(() -> upload(id)).isInstanceOf(AppException.class);
        } finally { finish.countDown(); executor.shutdownNow(); assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue(); }
    }
    @Test void deleteResponseAloneCannotReleaseCapacity() {
        UUID id = intent(3); upload(id); asActor(() -> intents.cancel(caller(), id));
        storage.remainAfterDelete = true; recovery.runOnce(Instant.now());
        assertThat(state(id)).isEqualTo("DELETE_PENDING"); assertThat(reserved(id)).isEqualTo(3);
        storage.remainAfterDelete = false; recovery.runOnce(Instant.now().plusSeconds(3601));
        assertThat(state(id)).isEqualTo("DELETED"); assertThat(reserved(id)).isZero();
    }
    @Test void lossOfResponseRecoversContentButNotUnknownWriterClosure() {
        UUID id = intent(3); storage.losePutResponse = true;
        assertThatThrownBy(() -> upload(id)).isInstanceOf(RuntimeException.class); expireWriter(id);
        recovery.runOnce(Instant.now());
        assertThat(state(id)).isEqualTo("QUARANTINED");
        asActor(() -> intents.cancel(caller(), id)); recovery.runOnce(Instant.now().plusSeconds(3601));
        assertThat(reserved(id)).isEqualTo(3); assertThat(storage.deletes.get()).isZero();
        assertThat(jdbc.queryForObject("SELECT writer_closed_at IS NULL FROM attachment_upload_attempts WHERE attachment_id=?", Boolean.class, id)).isTrue();
    }
    @Test void forgedMetadataCannotReplaceContentDigest() {
        UUID id = intent(3); storage.losePutResponse = true;
        assertThatThrownBy(() -> upload(id)).isInstanceOf(RuntimeException.class); expireWriter(id);
        storage.objects.put(attempt(id), new byte[]{4,5,6}); storage.lieAboutHash = true;
        recovery.runOnce(Instant.now());
        assertThat(state(id)).isEqualTo("DELETE_PENDING"); assertThat(reserved(id)).isEqualTo(3);
    }
    @Test void repeatedCleanupCannotDoubleRelease() {
        UUID id = intent(3); upload(id); asActor(() -> intents.cancel(caller(), id));
        recovery.runOnce(Instant.now()); recovery.runOnce(Instant.now().plusSeconds(3601));
        assertThat(state(id)).isEqualTo("DELETED"); assertThat(reserved(id)).isZero();
        assertThat(jdbc.queryForObject("SELECT reserved_bytes FROM attachment_capacity WHERE farm_id=?", Long.class, farm)).isZero();
    }
    @Test void finalizeRollbackRecoversAcknowledgedWriter() {
        UUID id=intent(3); failDb("attachments","UPDATE","NEW.state='QUARANTINED'");
        assertThatThrownBy(() -> upload(id)).isInstanceOf(RuntimeException.class);
        dropFailure(); recovery.runOnce(Instant.now());
        assertThat(state(id)).isEqualTo("QUARANTINED"); assertThat(storage.puts.get()).isEqualTo(1);
        asActor(() -> intents.cancel(caller(),id)); recovery.runOnce(Instant.now().plusSeconds(3601));
        assertThat(reserved(id)).isZero(); assertThat(storage.objects).isEmpty();
    }
    @Test void manyFailedDeletesRemainRetryable() {
        UUID id=intent(3); upload(id); asActor(() -> intents.cancel(caller(),id));
        storage.failDelete=true;
        Instant time=Instant.now();
        for (int failure=0;failure<12;failure++) { time=time.plusSeconds(3601); recovery.runOnce(time); }
        assertThat(state(id)).isEqualTo("DELETE_PENDING"); assertThat(reserved(id)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT io_failures FROM attachments WHERE id=?",Integer.class,id)).isEqualTo(12);
        storage.failDelete=false; recovery.runOnce(time.plusSeconds(3601));
        assertThat(state(id)).isEqualTo("DELETED"); assertThat(reserved(id)).isZero();
    }
    @Test void boundFileCannotEnterStorageCleanup() {
        UUID id=intent(3); upload(id);
        jdbc.update("UPDATE attachments SET state='BOUND',version=version+1,expires_at=? WHERE id=?",
                Timestamp.from(Instant.now().minusSeconds(1)),id);
        recovery.runOnce(Instant.now());
        assertThat(storage.deletes.get()).isZero(); assertThat(state(id)).isEqualTo("BOUND");
        assertThat(reserved(id)).isEqualTo(3);
    }
    @Test void recoveryDeadlineClosesBlockedStreamInsteadOfLeavingIoSlotHeld() {
        UUID id=intent(3); storage.losePutResponse=true;
        assertThatThrownBy(() -> upload(id)).isInstanceOf(AppException.class); expireWriter(id);
        var closed=new AtomicBoolean(); var released=new CountDownLatch(1); var readerExited=new CountDownLatch(1);
        InputStream blocked=new InputStream() {
            @Override public int read() throws IOException {
                try { if (!released.await(5,TimeUnit.SECONDS)) throw new IOException("Test read not released"); return -1; }
                catch (InterruptedException exception) { Thread.currentThread().interrupt(); throw new IOException(exception); }
                finally { readerExited.countDown(); }
            }
            @Override public void close() { closed.set(true); released.countDown(); }
        };
        storage.readFactory=() -> blocked;
        var bounded=new AttachmentRecoveryService(properties,journal,storage,concurrency,Duration.ofMillis(500));
        try {
            bounded.runOnce(Instant.now());
            await().atMost(Duration.ofSeconds(1)).untilAsserted(() -> assertThat(closed).isTrue());
            assertThat(reserved(id)).isEqualTo(3);
        } finally {
            try { blocked.close(); assertThat(readerExited.await(5,TimeUnit.SECONDS)).isTrue(); }
            catch (Exception exception) { throw new AssertionError(exception); }
        }
    }
    private Object upload(UUID id) { return asActor(() -> uploads.upload(caller(), id, "image/png", new ByteArrayInputStream(new byte[]{1,2,3}))); }
}
