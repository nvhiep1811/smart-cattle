package com.smartcattle.core_service.domain.attachment.internal;

import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Opt-in DB-backed recovery and immediate post-upload quarantine scanning, never silently skipped. */
@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(prefix="app.attachments.worker",name="enabled",havingValue="true")
public class AttachmentWorker {
    private static final int WAKE_THREADS = 2;
    private final AttachmentRecoveryService recovery;
    private final AttachmentProcessingService processing;
    private final AtomicInteger threadIndex = new AtomicInteger();
    private final ExecutorService wakeExecutor = Executors.newFixedThreadPool(WAKE_THREADS, r -> {
        Thread t = new Thread(r, "attachment-scan-wake-" + threadIndex.incrementAndGet());
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicBoolean wakePending = new AtomicBoolean();

    public int runOnce(Instant now) { return recovery.runOnce(now); }

    /** Triggers quarantine processing immediately after an upload commits, eliminating the scheduled poll wait. */
    public void wake() {
        if (closed.get()) return;
        wakePending.set(true);
        try {
            wakeExecutor.execute(() -> {
                while (!closed.get() && wakePending.getAndSet(false)) {
                    try {
                        processing.runOnce();
                    } catch (RuntimeException exception) {
                        log.warn("Attachment immediate processing unavailable; durable jobs retained");
                    }
                }
            });
        } catch (RejectedExecutionException ignored) {
            // Shutting down: durable DB rows stay queued for recovery on next start.
        }
    }

    @Scheduled(fixedDelayString="${app.attachments.worker.poll-delay:PT30S}")
    public void poll() {
        try { runOnce(Instant.now()); processing.runOnce(); }
        catch (RuntimeException exception) { log.warn("Attachment recovery unavailable; durable jobs retained"); }
    }

    @PreDestroy
    public void shutdown() {
        closed.set(true);
        wakeExecutor.shutdownNow();
    }
}
