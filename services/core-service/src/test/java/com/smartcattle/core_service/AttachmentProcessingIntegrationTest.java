package com.smartcattle.core_service;

import com.smartcattle.core_service.domain.attachment.AttachmentDtos.IntentRequest;
import com.smartcattle.core_service.domain.attachment.AttachmentModels.Purpose;
import com.smartcattle.core_service.domain.attachment.AttachmentProcessingService;
import com.smartcattle.core_service.integration.attachment.AttachmentScanner;
import com.smartcattle.core_service.integration.attachment.AttachmentValidation;
import com.smartcattle.core_service.integration.attachment.AttachmentValidationMain;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.time.Duration;
import org.springframework.transaction.support.TransactionTemplate;
import javax.imageio.ImageIO;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@Import(AttachmentProcessingIntegrationTest.ProcessingConfig.class)
class AttachmentProcessingIntegrationTest extends AttachmentStorageFixture {
    @Autowired AttachmentProcessingService processing;
    @Autowired FixtureScanner scanner;
    @Autowired FixtureValidation validation;
    @Autowired TransactionTemplate transactions;

    @BeforeEach void resetProcessing() { scanner.reset(); validation.unavailable=false; }

    @Test void cleanForAllThreeFormatsReadyOnce() throws Exception {
        for(String type:new String[]{"image/png","image/jpeg","application/pdf"}) {
            UUID id=upload(validBytes(type),type);
            assertThat(process(id)).isTrue(); assertThat(state(id)).isEqualTo("READY");
            assertThat(jdbc.queryForObject("SELECT verified_media_type FROM attachments WHERE id=?",String.class,id)).isEqualTo(type);
            assertThat(process(id)).isFalse();
        }
        assertThat(scanner.calls.get()).isEqualTo(3);
        assertThat(storage.puts.get()).isEqualTo(3);
    }

    @Test void invalidContentAndMalwareRetainCapacityUntilConfirmedCleanup() throws Exception {
        UUID malformed=upload(new byte[]{1,2,3},"image/png");
        assertThat(process(malformed)).isFalse(); assertThat(state(malformed)).isEqualTo("REJECTED");
        assertThat(reserved(malformed)).isEqualTo(3); assertThat(scanner.calls.get()).isZero();
        scanner.result=AttachmentScanner.Result.MALWARE;
        UUID malware=upload(validBytes("image/png"),"image/png");
        assertThat(process(malware)).isFalse(); assertThat(state(malware)).isEqualTo("REJECTED");
        recovery.runOnce(Instant.now().plusSeconds(1));
        assertThat(state(malformed)).isEqualTo("DELETED"); assertThat(reserved(malformed)).isZero();
        assertThat(state(malware)).isEqualTo("DELETED"); assertThat(reserved(malware)).isZero();
    }

    @Test void unavailableParserOrIncompleteScannerKeepsQuarantineAndRetry() throws Exception {
        UUID id=upload(validBytes("image/png"),"image/png");
        validation.unavailable=true;
        assertThat(process(id)).isFalse(); assertThat(state(id)).isEqualTo("QUARANTINED");
        assertThat(scanner.calls.get()).isZero();
        validation.unavailable=false;
        for(var status:new AttachmentScanner.Result[]{AttachmentScanner.Result.UNAVAILABLE,AttachmentScanner.Result.INCOMPLETE}) {
            due(id); scanner.result=status;
            assertThat(process(id)).isFalse(); assertThat(state(id)).isEqualTo("QUARANTINED");
            assertThat(reserved(id)).isPositive();
        }
        assertThat(jdbc.queryForObject("SELECT io_failures FROM attachments WHERE id=?",Integer.class,id)).isEqualTo(3);
        due(id); scanner.result=AttachmentScanner.Result.CLEAN;
        assertThat(process(id)).isTrue(); assertThat(state(id)).isEqualTo("READY");
    }

    @Test void checksumMismatchCannotReachScanner() throws Exception {
        UUID id=upload(validBytes("image/png"),"image/png");
        byte[] modified=storage.objects.get(attempt(id)).clone(); modified[modified.length-1]^=1;
        storage.objects.put(attempt(id),modified);
        assertThat(process(id)).isFalse(); assertThat(state(id)).isEqualTo("REJECTED");
        assertThat(scanner.calls.get()).isZero();
    }

    @Test void cancelledOrExpiredWhileScanningCannotBecomeReady() throws Exception {
        UUID cancelled=upload(validBytes("image/png"),"image/png");
        scanner.before=()->asActor(()->intents.cancel(caller(),cancelled));
        assertThat(process(cancelled)).isFalse(); assertThat(state(cancelled)).isEqualTo("DELETE_PENDING");
        scanner.before=()->{};
        UUID expired=upload(validBytes("image/png"),"image/png");
        scanner.before=()->jdbc.update("UPDATE attachments SET expires_at=? WHERE id=?",Timestamp.from(Instant.now().minusSeconds(1)),expired);
        assertThat(process(expired)).isFalse(); assertThat(state(expired)).isNotEqualTo("READY");
        recovery.runOnce(Instant.now().plusSeconds(5));
        assertThat(state(cancelled)).isEqualTo("DELETED"); assertThat(state(expired)).isEqualTo("DELETED");
    }

    @Test void finalizeFailureLeavesDurableJobWithoutAnotherPut() throws Exception {
        UUID id=upload(validBytes("image/png"),"image/png");
        failDb("attachments","UPDATE","NEW.state='READY'");
        assertThat(process(id)).isFalse(); assertThat(state(id)).isEqualTo("QUARANTINED"); assertThat(reserved(id)).isPositive();
        dropFailure(); due(id);
        assertThat(processing.runOnce()).isEqualTo(1); assertThat(state(id)).isEqualTo("READY");
        assertThat(storage.puts.get()).isEqualTo(1);
    }

    @Test void staleCompletionCannotClearSuccessorTokenOrAcceptExpiredLease() throws Exception {
        UUID id=upload(validBytes("image/png"),"image/png");
        UUID successor=UUID.randomUUID();
        scanner.before=()->jdbc.update("UPDATE attachments SET io_token=?,version=version+1 WHERE id=?",successor,id);
        assertThat(process(id)).isFalse(); assertThat(state(id)).isEqualTo("QUARANTINED");
        assertThat(jdbc.queryForObject("SELECT io_token FROM attachments WHERE id=?",UUID.class,id)).isEqualTo(successor);
        jdbc.update("UPDATE attachments SET io_lease_until=? WHERE id=?",Timestamp.from(Instant.now().minusSeconds(1)),id);
        due(id);
        scanner.before=()->jdbc.update("UPDATE attachments SET io_lease_until=? WHERE id=?",Timestamp.from(Instant.now().minusSeconds(1)),id);
        assertThat(process(id)).isFalse(); assertThat(state(id)).isEqualTo("QUARANTINED");
        scanner.before=()->{}; due(id);
        assertThat(process(id)).isTrue(); assertThat(state(id)).isEqualTo("READY");
        assertThat(storage.puts.get()).isEqualTo(1);
    }

    @Test void ttlCrossedWhileFinalizeWaitsForFarmLockNeverReady() throws Exception {
        UUID id=upload(validBytes("image/png"),"image/png");
        var executor=Executors.newSingleThreadExecutor();
        var locked=new CountDownLatch(1);
        var holder=new AtomicReference<Future<?>>();
        try {
            scanner.before=()->{
                holder.set(executor.submit(()->transactions.executeWithoutResult(status->{
                    jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE",UUID.class,farm);
                    Instant expiry=Instant.now().plusMillis(1500);
                    jdbc.update("UPDATE attachments SET expires_at=? WHERE id=?",Timestamp.from(expiry),id);
                    locked.countDown();
                    await().atMost(Duration.ofSeconds(3)).until(()->Boolean.TRUE.equals(jdbc.queryForObject(
                            "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname=current_database() AND wait_event_type='Lock' "
                                    +"AND query LIKE 'SELECT id FROM farms WHERE id=% FOR UPDATE')",Boolean.class)));
                    assertThat(Instant.now()).isBefore(expiry); // Prove finalize entered before TTL, then crossed it while blocked.
                    await().atMost(Duration.ofSeconds(3)).until(()->Instant.now().isAfter(expiry));
                })));
                await().atMost(Duration.ofSeconds(3)).until(()->locked.getCount()==0);
            };
            assertThat(process(id)).isFalse(); assertThat(state(id)).isNotEqualTo("READY");
            holder.get().get(4,TimeUnit.SECONDS);
        } finally { scanner.before=()->{}; executor.shutdownNow(); assertThat(executor.awaitTermination(5,TimeUnit.SECONDS)).isTrue(); }
    }

    private boolean process(UUID id) {
        return processing.process(id,attempt(id),jdbc.queryForObject("SELECT version FROM attachments WHERE id=?",Long.class,id));
    }
    private void due(UUID id) { jdbc.update("UPDATE attachments SET next_io_at=? WHERE id=?",Timestamp.from(Instant.now().minusSeconds(1)),id); }
    private UUID upload(byte[] bytes,String type) {
        String name=type.equals("application/pdf") ? "fixture.pdf" : type.equals("image/jpeg") ? "fixture.jpg" : "fixture.png";
        UUID id=asActor(()->intents.create(caller(),UUID.randomUUID().toString(),new IntentRequest(
                Purpose.SUPPORT_CONVERSATION_MESSAGE,parent,null,name,type,bytes.length)).id());
        asActor(()->uploads.upload(caller(),id,type,new ByteArrayInputStream(bytes))); return id;
    }
    private byte[] validBytes(String type) throws Exception {
        var bytes=new ByteArrayOutputStream();
        if(type.equals("application/pdf")) {
            try(var document=new PDDocument()) { document.addPage(new PDPage()); document.save(bytes); }
        } else ImageIO.write(new BufferedImage(3,2,BufferedImage.TYPE_INT_RGB),type.endsWith("jpeg") ? "jpeg" : "png",bytes);
        return bytes.toByteArray();
    }
    @TestConfiguration(proxyBeanMethods=false)
    static class ProcessingConfig {
        @Bean @Primary FixtureScanner fixtureScanner() { return new FixtureScanner(); }
        @Bean @Primary FixtureValidation fixtureValidation() { return new FixtureValidation(); }
    }
    static final class FixtureScanner implements AttachmentScanner {
        final AtomicInteger calls=new AtomicInteger(); volatile Result result=Result.CLEAN; volatile Runnable before=()->{};
        @Override public Result scan(Path file,long bytes) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(file).exists(); before.run(); calls.incrementAndGet(); return result;
        }
        void reset() { calls.set(0); result=Result.CLEAN; before=()->{}; }
    }
    static final class FixtureValidation implements AttachmentValidation {
        volatile boolean unavailable;
        @Override public Result validate(Path file,String type,long bytes) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            if(unavailable) return Result.unavailable();
            String result=AttachmentValidationMain.evaluate(file,type,bytes);
            return result.startsWith("VALID\t") ? new Result(Outcome.VALID,type) : Result.rejected();
        }
    }
}
