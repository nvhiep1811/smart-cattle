package com.smartcattle.core_service.domain.attachment.internal;

import com.smartcattle.core_service.config.properties.AttachmentProperties;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.State;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentUploadJournal.Work;
import com.smartcattle.core_service.integration.attachment.AttachmentObjectStorage;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.Duration;
import java.util.HexFormat;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
@Slf4j
public class AttachmentRecoveryService {
    private final AttachmentProperties properties;
    private final AttachmentUploadJournal journal;
    private final AttachmentObjectStorage storage;
    private final AttachmentConcurrencyGuard concurrency;
    private final Duration deadline;

    public AttachmentRecoveryService(AttachmentProperties properties, AttachmentUploadJournal journal,
            AttachmentObjectStorage storage, AttachmentConcurrencyGuard concurrency,
            @Value("${app.attachments.recovery-deadline:PT120S}") Duration deadline) {
        if (deadline.isNegative() || deadline.isZero() || deadline.compareTo(Duration.ofSeconds(120))>0) {
            throw new IllegalArgumentException("Attachment recovery deadline must be positive and at most 120 seconds");
        }
        this.properties=properties; this.journal=journal; this.storage=storage; this.concurrency=concurrency; this.deadline=deadline;
    }

    public int runOnce(Instant now) {
        if (!properties.enabled()) return 0;
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Recovery cannot hold a database transaction");
        int claimed=0;
        for (var id:journal.due(now)) {
            Work work=journal.claimWork(id,currentTime(now));
            if (work==null) continue;
            claimed++;
            var read=new ReadScope(System.nanoTime()+deadline.toNanos());
            try { concurrency.recover(() -> { reconcile(work,now,read); return null; },deadline,read::abort); }
            catch (RuntimeException exception) {
                try { journal.retry(work,currentTime(now),"STORAGE_UNAVAILABLE"); }
                catch (RuntimeException databaseUnavailable) { log.warn("Attachment recovery lease retained; database retry pending"); }
            }
        }
        return claimed;
    }

    private void reconcile(Work work,Instant now,ReadScope readScope) throws IOException {
        var attempt=work.attempt();
        if (work.manifest().state()==State.DELETE_PENDING) {
            if (attempt!=null && attempt.closedAt()==null) {
                journal.retry(work,currentTime(now),"UNKNOWN_WRITER");
                log.warn("Attachment cleanup retained: writer outcome unknown"); return;
            }
            if (attempt!=null && !attempt.status().equals("FENCED")) {
                storage.delete(attempt.farmId(),attempt.attachmentId(),attempt.id());
                if (storage.head(attempt.farmId(),attempt.attachmentId(),attempt.id()).isPresent()) {
                    journal.retry(work,currentTime(now),"DELETE_UNCONFIRMED"); return;
                }
            }
            journal.deleted(work,currentTime(now)); return;
        }
        if (attempt==null) { journal.retry(work,currentTime(now),"MISSING_ATTEMPT"); return; }
        var object=storage.head(attempt.farmId(),attempt.attachmentId(),attempt.id());
        if (object.isEmpty()) {
            journal.retry(work,currentTime(now),attempt.closedAt()==null ? "UNKNOWN_WRITER" : "OBJECT_ABSENT"); return;
        }
        if (object.get().bytes()!=attempt.bytes()) { journal.reconciled(work,false,currentTime(now)); return; }
        // Stream and compute digest: neither HEAD metadata nor ETag proves expected content.
        MessageDigest hash=digest(); long bytes=0;
        try (var input=storage.open(attempt.farmId(),attempt.attachmentId(),attempt.id())) {
            readScope.attach(input);
            byte[] buffer=new byte[8192]; int read;
            while (true) {
                readScope.check();
                read=input.read(buffer,0,(int)Math.min(buffer.length,attempt.bytes()-bytes+1));
                readScope.check();
                if (read==-1) break;
                bytes+=read;
                if (bytes>attempt.bytes()) { journal.reconciled(work,false,currentTime(now)); return; }
                hash.update(buffer,0,read);
            }
        } finally { readScope.detach(); }
        boolean valid=bytes==attempt.bytes() && HexFormat.of().formatHex(hash.digest()).equals(attempt.hash());
        journal.reconciled(work,valid,currentTime(now));
    }
    /** A scan timestamp selects the batch; it must not become the clock for later network work. */
    private static Instant currentTime(Instant floor) {
        Instant now=Instant.now();
        return now.isAfter(floor) ? now : floor;
    }
    private MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException exception) { throw new IllegalStateException(exception); }
    }
    private static final class ReadScope {
        private final long deadline;
        private final AtomicBoolean aborted=new AtomicBoolean();
        private final AtomicReference<InputStream> stream=new AtomicReference<>();
        private ReadScope(long deadline) { this.deadline=deadline; }
        private void attach(InputStream input) throws IOException {
            stream.set(input);
            if (aborted.get()) { input.close(); throw new IOException("Attachment read expired"); }
            check();
        }
        private void check() throws IOException {
            if (aborted.get() || System.nanoTime()>=deadline) throw new IOException("Attachment read deadline exceeded");
        }
        private void abort() {
            aborted.set(true);
            InputStream input=stream.getAndSet(null);
            if (input!=null) {
                try { input.close(); } catch (IOException exception) { log.warn("Attachment recovery stream abort unavailable"); }
            }
        }
        private void detach() { stream.set(null); }
    }
}
