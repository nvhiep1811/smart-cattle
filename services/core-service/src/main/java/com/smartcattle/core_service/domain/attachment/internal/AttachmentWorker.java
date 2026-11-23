package com.smartcattle.core_service.domain.attachment.internal;

import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Opt-in DB-backed recovery. Quarantine scanning is added in A3, never silently skipped. */
@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(prefix="app.attachments.worker",name="enabled",havingValue="true")
public class AttachmentWorker {
    private final AttachmentRecoveryService recovery;
    private final AttachmentProcessingService processing;
    public int runOnce(Instant now) { return recovery.runOnce(now); }
    @Scheduled(fixedDelayString="${app.attachments.worker.poll-delay:PT30S}")
    public void poll() {
        try { runOnce(Instant.now()); processing.runOnce(); }
        catch (RuntimeException exception) { log.warn("Attachment recovery unavailable; durable jobs retained"); }
    }
}
