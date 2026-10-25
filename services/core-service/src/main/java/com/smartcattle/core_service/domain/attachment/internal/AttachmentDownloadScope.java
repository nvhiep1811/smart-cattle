package com.smartcattle.core_service.domain.attachment.internal;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** One watchdog per held download slot; ownership ends only after stream and watchdog exit. */
final class AttachmentDownloadScope implements AutoCloseable {
    private final AtomicReference<InputStream> input=new AtomicReference<>();
    private final AtomicBoolean stopped=new AtomicBoolean(),expired=new AtomicBoolean();
    private final long deadline;
    private final Thread watchdog;

    AttachmentDownloadScope(Duration timeout) {
        deadline=System.nanoTime()+timeout.toNanos();
        watchdog=Thread.ofVirtual().name("attachment-download-deadline").start(()->{
            try { Thread.sleep(timeout); }
            catch(InterruptedException cancelled) { return; }
            if(stopped.compareAndSet(false,true)) {
                expired.set(true);
                try { closeInput(); }
                catch(IOException ignored) { /* The reader still owns its permit until its actual exit. */ }
            }
        });
    }

    InputStream attach(InputStream stream) throws IOException {
        input.set(stream);
        if(stopped.get()) {
            closeInput(); // An open call may hand off a stream after the watchdog has already expired.
            throw new IOException("Attachment transfer deadline elapsed");
        }
        verify();
        return stream;
    }

    void verify() throws IOException {
        if(expired.get() || System.nanoTime()-deadline>=0) throw new IOException("Attachment transfer deadline elapsed");
    }

    private void closeInput() throws IOException {
        InputStream stream=input.getAndSet(null);
        if(stream!=null) stream.close(); // R2 adapter aborts instead of draining the remaining object.
    }

    @Override public void close() throws IOException {
        // Never interrupt an abort which has started: interruption is not evidence that I/O exited.
        if(stopped.compareAndSet(false,true)) watchdog.interrupt();
        try { closeInput(); }
        finally {
            boolean interrupted=false;
            while(watchdog.isAlive()) {
                try { watchdog.join(); }
                catch(InterruptedException interruption) { interrupted=true; }
            }
            if(interrupted) Thread.currentThread().interrupt();
        }
    }
}
