package com.smartcattle.core_service.integration.attachment;

import com.smartcattle.core_service.testsupport.attachment.AttachmentStorageFixture;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.UploadResult;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentUploadService;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.State;
import java.io.ByteArrayInputStream;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.io.InputStream;
import com.smartcattle.core_service.config.properties.AttachmentProperties;
import com.smartcattle.core_service.config.properties.R2Properties;
import com.smartcattle.core_service.integration.attachment.AttachmentStorageConfiguration;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

class AttachmentUploadIntegrationTest extends AttachmentStorageFixture {
    @Test void dbFailureMeansZeroPuts() {
        UUID id = intent(3);
        failDb("attachment_upload_attempts", "INSERT", "true");
        assertThatThrownBy(() -> upload(id, new byte[]{1,2,3})).isInstanceOf(RuntimeException.class);
        assertThat(storage.puts.get()).isZero();
        assertThat(state(id)).isEqualTo("PENDING_UPLOAD");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attachment_upload_attempts WHERE attachment_id=?", Long.class, id)).isZero();
        assertThat(reserved(id)).isEqualTo(3);
    }
    @Test void changedReplayBytesCannotOverwrite() {
        UUID id = intent(3);
        var first = upload(id, new byte[]{1,2,3});
        assertThat(first.replay()).isFalse();
        assertThat(first.attachment().state()).isEqualTo(State.QUARANTINED);
        assertThat(first.attachment().mediaType()).isNull();
        assertThat(storage.lastSpool).doesNotExist();
        assertThat(upload(id, new byte[]{1,2,3}).replay()).isTrue();
        assertThatThrownBy(() -> upload(id, new byte[]{4,5,6})).isInstanceOf(AppException.class);
        assertThat(storage.puts.get()).isEqualTo(1);
        assertThat(storage.objects.get(attempt(id))).containsExactly(1,2,3);
    }
    @Test void exactBytesAndMediaTypeRequiredBeforePut() {
        UUID id = intent(3);
        assertThatThrownBy(() -> upload(id, new byte[]{1,2,3,4})).isInstanceOf(AppException.class);
        assertThatThrownBy(() -> upload(id, new byte[]{1,2})).isInstanceOf(AppException.class);
        assertThatThrownBy(() -> asActor(() -> uploads.upload(caller(), id, "application/pdf", new ByteArrayInputStream(new byte[]{1,2,3}))))
                .isInstanceOf(AppException.class);
        assertThat(storage.puts.get()).isZero();
        assertThat(state(id)).isEqualTo("PENDING_UPLOAD");
    }
    @Test void revokedActorCannotReplayOrPut() {
        UUID id = intent(3); upload(id, new byte[]{1,2,3});
        jdbc.update("UPDATE users SET enabled=false WHERE id=?", actor.getId());
        assertThatThrownBy(() -> upload(id, new byte[]{1,2,3})).isInstanceOf(AppException.class);
        assertThat(storage.puts.get()).isEqualTo(1);
    }
    @Test void expiredIntentNeverStartsWriter() {
        UUID id = intent(3);
        jdbc.update("UPDATE attachments SET expires_at=? WHERE id=?", Timestamp.from(Instant.now().minusSeconds(1)), id);
        assertThatThrownBy(() -> upload(id, new byte[]{1,2,3})).isInstanceOf(AppException.class);
        assertThat(storage.puts.get()).isZero();
    }
    @Test void aclRecheckedAfterSpoolingBeforeClaim() {
        UUID id = intent(3);
        var body = new ByteArrayInputStream(new byte[]{1,2,3}) {
            private boolean revoked;
            @Override public synchronized int read(byte[] bytes,int offset,int length) {
                if (!revoked) { revoked=true; jdbc.update("UPDATE users SET enabled=false WHERE id=?",actor.getId()); }
                return super.read(bytes,offset,length);
            }
        };
        assertThatThrownBy(() -> asActor(() -> uploads.upload(caller(),id,"image/png",body))).isInstanceOf(AppException.class);
        assertThat(storage.puts.get()).isZero(); assertThat(state(id)).isEqualTo("PENDING_UPLOAD");
    }
    @Test void rejectedTypeStillClosesOwnedRequestStream() {
        UUID id=intent(3); var closed=new AtomicBoolean();
        var body=new ByteArrayInputStream(new byte[]{1,2,3}) {
            @Override public void close() { closed.set(true); }
        };
        assertThatThrownBy(() -> asActor(() -> uploads.upload(caller(),id,"application/pdf",body))).isInstanceOf(AppException.class);
        assertThat(closed).isTrue(); assertThat(storage.puts.get()).isZero();
    }
    @Test void deniedActorStillClosesOwnedRequestStream() {
        UUID id=intent(3); var closed=new AtomicBoolean();
        jdbc.update("UPDATE users SET enabled=false WHERE id=?",actor.getId());
        var body=new ByteArrayInputStream(new byte[]{1,2,3}) {
            @Override public void close() { closed.set(true); }
        };
        assertThatThrownBy(() -> asActor(() -> uploads.upload(caller(),id,"image/png",body))).isInstanceOf(AppException.class);
        assertThat(closed).isTrue(); assertThat(storage.puts.get()).isZero();
    }
    @Test void permitLostBeforeDispatchCanReleaseKnownUnsentAttempt() {
        UUID id=intent(3);
        var body=new ByteArrayInputStream(new byte[]{1,2,3}) {
            @Override public synchronized int read(byte[] bytes,int offset,int length) {
                int value=super.read(bytes,offset,length);
                if (value==-1) redis.delete("attachment:upload:"+actor.getId());
                return value;
            }
        };
        assertThatThrownBy(() -> asActor(() -> uploads.upload(caller(),id,"image/png",body))).isInstanceOf(AppException.class);
        assertThat(storage.puts.get()).isZero();
        asActor(() -> intents.cancel(caller(),id)); recovery.runOnce(Instant.now());
        assertThat(state(id)).isEqualTo("DELETED"); assertThat(reserved(id)).isZero();
    }
    @Test void timedOutPutRetainsSpoolUntilRealWriterFinishes() throws Exception {
        UUID id=intent(3); var finish=new CountDownLatch(1); var entered=new CountDownLatch(1);
        storage.beforePut=() -> {
            entered.countDown();
            try { if (!finish.await(30,TimeUnit.SECONDS)) throw new AssertionError("No writer release"); }
            catch (InterruptedException exception) { Thread.currentThread().interrupt(); throw new AssertionError(exception); }
        };
        // The deadline includes PostgreSQL/Redis admission, not only PUT. Give setup
        // headroom under full-suite load, and prove that the blocked writer was reached.
        var bounded=new AttachmentUploadService(properties,journal,intents,storage,concurrency,"",Duration.ofSeconds(5));
        try {
            assertThatThrownBy(() -> asActor(() -> bounded.upload(caller(),id,"image/png",new ByteArrayInputStream(new byte[]{1,2,3}))))
                    .isInstanceOf(AppException.class);
            assertThat(entered.getCount()).as("PUT writer entered before request deadline").isZero();
            assertThat(storage.lastSpool).exists();
            finish.countDown();
            await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                assertThat(jdbc.queryForObject("SELECT writer_closed_at IS NOT NULL FROM attachment_upload_attempts WHERE attachment_id=?",Boolean.class,id)).isTrue();
                assertThat(storage.lastSpool).doesNotExist();
            });
            asActor(() -> intents.cancel(caller(),id)); recovery.runOnce(Instant.now().plusSeconds(3601));
            assertThat(reserved(id)).isZero(); assertThat(storage.objects).isEmpty();
        } finally {
            finish.countDown();
            try {
                if (entered.getCount()==0) {
                    await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(storage.puts.get()).isEqualTo(1));
                }
            } finally { bounded.close(); }
        }
    }
    @Test void spoolDeadlineStopsTrickleEvenWhenStreamCloseIsNoOp() {
        UUID id=intent(100); var release=new AtomicBoolean();
        InputStream trickle=new InputStream() {
            private int count;
            @Override public int read() {
                if (release.get() || count++>=100) return -1;
                try { Thread.sleep(100); } catch (InterruptedException exception) { Thread.currentThread().interrupt(); }
                return 1;
            }
            @Override public int read(byte[] bytes,int offset,int length) { int value=read(); if (value!=-1) bytes[offset]=(byte)value; return value==-1 ? -1 : 1; }
        };
        var bounded=new AttachmentUploadService(properties,journal,intents,storage,concurrency,"",Duration.ofMillis(300));
        try {
            assertThatThrownBy(() -> asActor(() -> bounded.upload(caller(),id,"image/png",trickle))).isInstanceOf(AppException.class);
            await().atMost(Duration.ofSeconds(1)).untilAsserted(() -> {
                try (var first=concurrency.acquireUpload(actor.getId()); var second=concurrency.acquireUpload(actor.getId())) {
                    assertThat(first).isNotNull(); assertThat(second).isNotNull();
                }
            });
            assertThat(storage.puts.get()).isZero(); assertThat(state(id)).isEqualTo("PENDING_UPLOAD");
        } finally { release.set(true); bounded.close(); }
    }
    @Test void disabledModuleClosesOwnedBodyWithoutIo() {
        var closed=new AtomicBoolean();
        var body=new ByteArrayInputStream(new byte[]{1,2,3}) { @Override public void close() { closed.set(true); } };
        var disabled=new AttachmentUploadService(new AttachmentProperties(false,0,0),journal,intents,storage,concurrency,"",Duration.ofSeconds(120));
        try {
            assertThatThrownBy(() -> disabled.upload(caller(),UUID.randomUUID(),"image/png",body)).isInstanceOf(AppException.class);
            assertThat(closed).isTrue(); assertThat(storage.puts.get()).isZero();
        } finally { disabled.close(); }
    }
    @Test void unavailablePrivateStorageDoesNotCreateUnknownWriter() {
        UUID id=intent(3);
        var unavailable=new AttachmentStorageConfiguration().attachmentObjectStorage(properties,new R2Properties("","","",""),"");
        var configured=new AttachmentUploadService(properties,journal,intents,unavailable,concurrency,"",Duration.ofSeconds(120));
        try {
            assertThatThrownBy(() -> asActor(() -> configured.upload(caller(),id,"image/png",new ByteArrayInputStream(new byte[]{1,2,3}))))
                    .isInstanceOf(AppException.class);
            assertThat(state(id)).isEqualTo("PENDING_UPLOAD");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM attachment_upload_attempts WHERE attachment_id=?",Long.class,id)).isZero();
            asActor(() -> intents.cancel(caller(),id)); assertThat(reserved(id)).isZero();
        } finally { configured.close(); unavailable.close(); }
    }
    private UploadResult upload(UUID id, byte[] bytes) {
        return asActor(() -> uploads.upload(caller(), id, "image/png", new ByteArrayInputStream(bytes)));
    }
}
