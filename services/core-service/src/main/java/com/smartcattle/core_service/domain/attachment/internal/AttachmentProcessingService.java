package com.smartcattle.core_service.domain.attachment.internal;

import com.smartcattle.core_service.config.properties.AttachmentProperties;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentUploadJournal.Work;
import com.smartcattle.core_service.integration.attachment.AttachmentObjectStorage;
import com.smartcattle.core_service.integration.attachment.AttachmentScanner;
import com.smartcattle.core_service.integration.attachment.AttachmentValidation;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Durable quarantine processing; no database transaction encloses storage, parser or scanner I/O. */
@Service
@Slf4j
public class AttachmentProcessingService {
    private final AttachmentProperties properties;
    private final AttachmentUploadJournal journal;
    private final AttachmentObjectStorage storage;
    private final AttachmentValidation validation;
    private final AttachmentScanner scanner;
    private final AttachmentConcurrencyGuard concurrency;
    private final Path base;
    private final AtomicBoolean closed=new AtomicBoolean();
    private final Set<ReadScope> active=ConcurrentHashMap.newKeySet();

    public AttachmentProcessingService(AttachmentProperties properties,AttachmentUploadJournal journal,AttachmentObjectStorage storage,
            AttachmentValidation validation,AttachmentScanner scanner,AttachmentConcurrencyGuard concurrency,
            @Value("${app.attachments.spool-dir:}") String spoolDirectory) {
        this.properties=properties; this.journal=journal; this.storage=storage; this.validation=validation;
        this.scanner=scanner; this.concurrency=concurrency;
        this.base=spoolDirectory.isBlank() ? Path.of(System.getProperty("java.io.tmpdir")) : Path.of(spoolDirectory).toAbsolutePath();
    }
    public int runOnce() {
        if(!properties.enabled() || closed.get()) return 0;
        int ready=0;
        for(var candidate:journal.processingDue(Instant.now())) if(process(candidate.id(),candidate.attemptId(),candidate.version())) ready++;
        return ready;
    }
    public boolean process(UUID id,UUID attemptId,long version) {
        if(!properties.enabled() || closed.get()) return false;
        if(TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Processing cannot hold a transaction");
        Work work=journal.claimProcessing(id,attemptId,version,Instant.now());
        if(work==null) return false;
        var scope=new ReadScope(System.nanoTime()+Duration.ofSeconds(120).toNanos()); active.add(scope);
        try { return concurrency.recover(()->{
            try { return inspect(work,scope); } finally { active.remove(scope); }
        },Duration.ofSeconds(120),scope::abort); }
        catch(RuntimeException failure) {
            if(!scope.attached.get()) active.remove(scope);
            retry(work,"PROCESSING_UNAVAILABLE"); return false;
        }
    }

    private boolean inspect(Work work,ReadScope scope) throws IOException {
        Path directory=null;
        try {
            scope.check(); Files.createDirectories(base);
            if(Files.isSymbolicLink(base)) throw new IOException("Invalid processing spool root");
            directory=Files.createTempDirectory(base,"attachment-processing-");
            if(Files.getFileStore(directory).supportsFileAttributeView("posix")) Files.setPosixFilePermissions(directory,PosixFilePermissions.fromString("rwx------"));
            Path file=directory.resolve("input.bin");
            var attempt=work.attempt(); MessageDigest hash=digest(); long bytes=0;
            try(var input=storage.open(attempt.farmId(),attempt.attachmentId(),attempt.id()); var output=Files.newOutputStream(file)) {
                scope.attach(input); byte[] buffer=new byte[8192];
                while(true) {
                    scope.check(); int count=input.read(buffer,0,(int)Math.min(buffer.length,attempt.bytes()-bytes+1)); scope.check();
                    if(count==-1) break; bytes+=count;
                    if(bytes>attempt.bytes()) return reject(work,"CONTENT_MISMATCH");
                    output.write(buffer,0,count); hash.update(buffer,0,count);
                }
            } finally { scope.detach(); }
            if(bytes!=attempt.bytes() || !HexFormat.of().formatHex(hash.digest()).equals(attempt.hash())) return reject(work,"CONTENT_MISMATCH");
            scope.check();
            var parsed=validation.validate(file,work.manifest().declaredMediaType(),bytes);
            if(parsed==null || parsed.outcome()==AttachmentValidation.Outcome.UNAVAILABLE) { retry(work,"PARSER_UNAVAILABLE"); return false; }
            if(parsed.outcome()!=AttachmentValidation.Outcome.VALID || !work.manifest().declaredMediaType().equals(parsed.mediaType())) {
                return reject(work,"VALIDATION_REJECTED");
            }
            scope.check(); var scanned=scanner.scan(file,bytes); scope.check();
            if(scanned==AttachmentScanner.Result.MALWARE) return reject(work,"MALWARE");
            if(scanned!=AttachmentScanner.Result.CLEAN) { retry(work,"SCAN_INCOMPLETE"); return false; }
            return journal.completeProcessing(work,parsed.mediaType(),null,Instant.now());
        } finally {
            if(directory!=null) {
                try { Files.deleteIfExists(directory.resolve("input.bin")); Files.deleteIfExists(directory); }
                catch(IOException failure) { log.warn("Attachment processing owned spool cleanup unavailable"); }
            }
        }
    }
    private boolean reject(Work work,String reason) { journal.completeProcessing(work,null,reason,Instant.now()); return false; }
    private void retry(Work work,String reason) {
        try { journal.retry(work,Instant.now(),reason); }
        catch(RuntimeException unavailable) { log.warn("Attachment processing durable lease retained for retry"); }
    }
    private MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch(NoSuchAlgorithmException failure) { throw new IllegalStateException(failure); }
    }
    @PreDestroy public void close() { closed.set(true); active.forEach(scope -> scope.abort()); }
    private static final class ReadScope {
        private final long deadline;
        private final AtomicBoolean aborted=new AtomicBoolean();
        private final AtomicBoolean attached=new AtomicBoolean();
        private final AtomicReference<InputStream> input=new AtomicReference<>();
        ReadScope(long deadline) { this.deadline=deadline; }
        void attach(InputStream stream) throws IOException {
            attached.set(true); input.set(stream);
            if(aborted.get()) { stream.close(); throw new IOException("Attachment processing read aborted"); }
            check();
        }
        void detach() { input.set(null); }
        void check() throws IOException { if(aborted.get() || System.nanoTime()>=deadline) throw new IOException("Attachment processing deadline exceeded"); }
        void abort() {
            aborted.set(true); InputStream stream=input.getAndSet(null);
            if(stream!=null) try { stream.close(); } catch(IOException failure) { log.warn("Attachment processing stream abort unavailable"); }
        }
    }
}
