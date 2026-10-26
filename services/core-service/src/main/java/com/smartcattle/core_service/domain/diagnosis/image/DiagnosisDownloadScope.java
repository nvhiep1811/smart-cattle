package com.smartcattle.core_service.domain.diagnosis.image;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Starts before provider open; permit owner must close this scope before returning its slot. */
final class DiagnosisDownloadScope implements AutoCloseable {
    private final AtomicReference<InputStream> input=new AtomicReference<>();
    private final AtomicReference<OutputStream> output=new AtomicReference<>();
    private final AtomicBoolean stopped=new AtomicBoolean(),expired=new AtomicBoolean();
    private final long deadline;
    private final Thread watchdog;
    DiagnosisDownloadScope(Duration timeout) {
        if(timeout==null || timeout.isZero() || timeout.isNegative() || timeout.compareTo(Duration.ofSeconds(30))>0)
            throw new IllegalArgumentException("Diagnosis deadline must be positive and at most 30s");
        deadline=System.nanoTime()+timeout.toNanos();
        watchdog=Thread.ofVirtual().name("diagnosis-download-deadline").start(() -> {
            try {Thread.sleep(timeout);} catch(InterruptedException cancelled) {return;}
            if(stopped.compareAndSet(false,true)) {
                expired.set(true);
                try {closeInput();} catch(IOException ignored) { /* Ownership retained until actual exit. */ }
                OutputStream stream=output.getAndSet(null);
                if(stream!=null) try {stream.close();} catch(IOException ignored) { /* Client disconnected. */ }
            }
        });
    }
    InputStream attach(InputStream stream) throws IOException {
        input.set(stream);
        if(stopped.get()) {closeInput();throw new IOException("Diagnosis transfer deadline elapsed");}
        verify();return stream;
    }
    OutputStream attachOutput(OutputStream stream) throws IOException {
        output.set(stream);
        if(stopped.get()) {output.compareAndSet(stream,null);stream.close();throw new IOException("Diagnosis transfer deadline elapsed");}
        verify();return stream;
    }
    Duration remaining() throws IOException {verify();return Duration.ofNanos(Math.max(1,deadline-System.nanoTime()));}
    void verify() throws IOException {
        if(expired.get() || stopped.get() || System.nanoTime()-deadline>=0) throw new IOException("Diagnosis transfer deadline elapsed");
    }
    private void closeInput() throws IOException {InputStream stream=input.getAndSet(null);if(stream!=null) stream.close();}
    @Override public void close() throws IOException {
        if(stopped.compareAndSet(false,true)) watchdog.interrupt();
        try {closeInput();} finally {
            boolean interrupted=false;
            while(watchdog.isAlive()) try {watchdog.join();} catch(InterruptedException e) {interrupted=true;}
            output.set(null);
            if(interrupted) Thread.currentThread().interrupt();
        }
    }
}
