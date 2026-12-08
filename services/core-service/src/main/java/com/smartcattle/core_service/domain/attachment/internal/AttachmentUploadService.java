package com.smartcattle.core_service.domain.attachment.internal;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.config.properties.AttachmentProperties;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.UploadResult;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentConcurrencyGuard.Permit;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentUploadJournal.Claim;
import com.smartcattle.core_service.integration.attachment.AttachmentObjectStorage;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Orchestrates committed DB stages and bounded streamed I/O; deliberately not @Transactional. */
@Service
@Slf4j
public class AttachmentUploadService {
    private final AttachmentProperties properties;
    private final AttachmentUploadJournal journal;
    private final AttachmentIntentService intents;
    private final AttachmentObjectStorage storage;
    private final AttachmentConcurrencyGuard concurrency;
    private final String spoolDirectory;
    private final Duration uploadDeadline;
    private final Optional<AttachmentWorker> worker;
    private final AtomicBoolean shuttingDown=new AtomicBoolean();
    private Path spoolRoot;

    public AttachmentUploadService(AttachmentProperties properties, AttachmentUploadJournal journal, AttachmentIntentService intents,
            AttachmentObjectStorage storage, AttachmentConcurrencyGuard concurrency,
            String spoolDirectory, Duration uploadDeadline) {
        this(properties, journal, intents, storage, concurrency, spoolDirectory, uploadDeadline, Optional.empty());
    }

    @Autowired
    public AttachmentUploadService(AttachmentProperties properties, AttachmentUploadJournal journal, AttachmentIntentService intents,
            AttachmentObjectStorage storage, AttachmentConcurrencyGuard concurrency,
            @Value("${app.attachments.spool-dir:}") String spoolDirectory,
            @Value("${app.attachments.upload-deadline:PT120S}") Duration uploadDeadline,
            Optional<AttachmentWorker> worker) {
        this.properties=properties; this.journal=journal; this.intents=intents; this.storage=storage;
        this.concurrency=concurrency; this.spoolDirectory=spoolDirectory;
        if (uploadDeadline.isNegative() || uploadDeadline.isZero() || uploadDeadline.compareTo(Duration.ofSeconds(120))>0) {
            throw new IllegalArgumentException("Attachment upload deadline must be positive and at most 120 seconds");
        }
        this.uploadDeadline=uploadDeadline;
        this.worker=worker == null ? Optional.empty() : worker;
    }

    public UploadResult upload(Caller caller, UUID id, String mediaType, InputStream body) {
        if (body == null) throw new AppException(ErrorCode.INVALID_INPUT);
        long deadline=System.nanoTime()+uploadDeadline.toNanos();
        try (body) {
            if (!properties.enabled() || shuttingDown.get()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
            if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Upload cannot run in a database transaction");
            var before=journal.inspect(caller,id); // Authorize before consuming untrusted bytes or opening a temp file.
            if (!before.declaredMediaType().equals(mediaType)) throw new AppException(ErrorCode.INVALID_INPUT,"Media type differs from upload intent");
            storage.requireAvailable(); // Missing local configuration is not an unknown remote writer.
            try (var permit=concurrency.acquireUpload(caller.userId());
                 var file=new OwnedSpool(Files.createTempFile(root(),UUID.randomUUID().toString(),".bin"))) {
                Duration spoolBudget=remaining(deadline);
                String hash=concurrency.call(permit,() -> spool(body,file.path,before.expectedBytes(),deadline),spoolBudget,file.hold());
                var claim=journal.claim(caller,id,before.expectedBytes(),hash,Instant.now()); // Committed before PUT.
                if (claim.replay()) return new UploadResult(intents.get(caller,id),true);
                store(claim,file,permit,deadline);
                var finished=journal.finish(caller,claim.attempt());
                worker.ifPresent(AttachmentWorker::wake);
                return new UploadResult(finished,false);
            }
        } catch (IOException exception) { throw new AppException(ErrorCode.SERVICE_UNAVAILABLE,"Attachment spool unavailable"); }
    }

    private void store(Claim claim,OwnedSpool file,Permit permit,long deadline) {
        try {
            Duration putBudget=remaining(deadline);
            concurrency.call(permit,() -> { putAndAcknowledge(claim,file.path,deadline); return null; },putBudget,file.hold());
        } catch (RuntimeException failure) {
            try { journal.fenceClaimed(claim.attempt(),Instant.now()); }
            catch (RuntimeException unavailable) { log.warn("Attachment undispatched claim retained for durable recovery"); }
            throw failure;
        }
    }

    private void putAndAcknowledge(Claim claim,Path file,long deadline) {
        try {
            remaining(deadline);
            if (!journal.dispatch(claim.attempt(),Instant.now())) throw new AppException(ErrorCode.CONFLICT);
            remaining(deadline);
        } catch (RuntimeException neverInvoked) {
            journal.fenceBeforeStorage(claim.attempt(),Instant.now()); throw neverInvoked;
        }
        try { storage.put(claim.attempt().farmId(),claim.manifest().id(),claim.attempt().id(),file,claim.attempt().hash()); }
        catch (RuntimeException failure) {
            try { journal.unknown(claim.attempt(),Instant.now()); }
            catch (RuntimeException unavailable) { log.warn("Attachment unknown writer retained in durable manifest"); }
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE,"Attachment upload outcome is unresolved");
        }
        journal.acknowledge(claim.attempt(),Instant.now()); // Persists late success after request timeout.
    }

    private String spool(InputStream input,Path file,long expected,long deadline) throws IOException {
        MessageDigest hash=digest(); long total=0;
        try (var output=Files.newOutputStream(file)) {
            byte[] buffer=new byte[8192]; int read;
            while (true) {
                remaining(deadline);
                read=input.read(buffer,0,(int)Math.min(buffer.length,expected-total+1));
                remaining(deadline);
                if (read==-1) break;
                total+=read;
                if (total>expected) throw new AppException(ErrorCode.REQUEST_TOO_LARGE);
                output.write(buffer,0,read); hash.update(buffer,0,read);
            }
        }
        if (total!=expected) throw new AppException(ErrorCode.INVALID_INPUT,"Upload byte count differs from intent");
        return HexFormat.of().formatHex(hash.digest());
    }
    private synchronized Path root() throws IOException {
        if (shuttingDown.get()) throw new IOException("Attachment spool is shutting down");
        if (spoolRoot!=null) return spoolRoot;
        Path base=spoolDirectory.isBlank() ? Path.of(System.getProperty("java.io.tmpdir")) : Path.of(spoolDirectory).toAbsolutePath();
        Files.createDirectories(base);
        if (Files.isSymbolicLink(base)) throw new IOException("Spool root cannot be a symbolic link");
        spoolRoot=Files.createTempDirectory(base,"smartcattle-attachments-");
        if (Files.getFileStore(spoolRoot).supportsFileAttributeView("posix")) {
            Files.setPosixFilePermissions(spoolRoot,PosixFilePermissions.fromString("rwx------"));
        }
        return spoolRoot;
    }
    private Duration remaining(long deadline) {
        long nanos=deadline-System.nanoTime();
        if (nanos<=0) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE,"Attachment upload deadline exceeded");
        return Duration.ofNanos(nanos);
    }
    private MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException exception) { throw new IllegalStateException(exception); }
    }
    private void remove(Path file) {
        try { Files.deleteIfExists(file); }
        catch (IOException exception) { log.warn("Attachment spool cleanup deferred until owned I/O exits"); }
    }
    private final class OwnedSpool implements AutoCloseable {
        private final Path path;
        private final AtomicBoolean mainClosed=new AtomicBoolean();
        private int owners=1;
        private OwnedSpool(Path path) { this.path=path; }
        private synchronized Runnable hold() {
            if (owners==0) throw new IllegalStateException("Spool already closed");
            owners++;
            var released=new AtomicBoolean();
            return () -> { if (released.compareAndSet(false,true)) release(); };
        }
        private synchronized void release() {
            if (--owners==0) { remove(path); if (shuttingDown.get()) cleanRoot(); }
        }
        @Override public void close() { if (mainClosed.compareAndSet(false,true)) release(); }
    }
    @PreDestroy public synchronized void close() {
        shuttingDown.set(true); cleanRoot();
    }
    private synchronized void cleanRoot() {
        if (spoolRoot==null) return;
        try { Files.deleteIfExists(spoolRoot); } // Non-recursive: never remove another writer's files.
        catch (DirectoryNotEmptyException exception) { log.debug("Attachment spool root retained until owned I/O exits"); }
        catch (IOException exception) { log.warn("Attachment spool root cleanup unavailable"); }
    }
}
