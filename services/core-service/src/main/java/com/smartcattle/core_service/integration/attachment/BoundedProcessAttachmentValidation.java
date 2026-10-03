package com.smartcattle.core_service.integration.attachment;

import jakarta.annotation.PreDestroy;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;

/** Enforced process budgets, not an OS security sandbox. At most two owned JVMs per instance. */
@Slf4j
public final class BoundedProcessAttachmentValidation implements AttachmentValidation,AutoCloseable {
    private final String classpath;
    private final String mainClass;
    private final Path base;
    private final Duration timeout;
    private final Semaphore slots=new Semaphore(2);
    private final Map<Process,OwnedJob> running=new ConcurrentHashMap<>();
    private final AtomicBoolean closed=new AtomicBoolean();

    public BoundedProcessAttachmentValidation(String classpath,String mainClass,Path base,Duration timeout) {
        if(classpath==null || mainClass==null || base==null || timeout==null || timeout.isNegative() || timeout.isZero()
                || timeout.compareTo(Duration.ofSeconds(5))>0 || classpath.indexOf('\n')>=0 || classpath.indexOf('\r')>=0) {
            throw new IllegalArgumentException("Invalid parser configuration");
        }
        this.classpath=classpath; this.mainClass=mainClass; this.base=base.toAbsolutePath(); this.timeout=timeout;
    }

    @Override public Result validate(Path source,String type,long bytes) {
        if(!AttachmentValidation.allowed(type) || bytes<=0 || bytes>10*1024*1024
                || (!type.equals("application/pdf") && bytes>5*1024*1024)) return Result.rejected();
        if(classpath.isBlank() || closed.get() || !slots.tryAcquire()) return Result.unavailable();
        OwnedJob job=new OwnedJob(); Process process=null;
        try {
            Files.createDirectories(base); if(Files.isSymbolicLink(base)) return Result.unavailable();
            job.directory=Files.createTempDirectory(base,"attachment-parser-");
            if(Files.getFileStore(job.directory).supportsFileAttributeView("posix")) {
                Files.setPosixFilePermissions(job.directory,PosixFilePermissions.fromString("rwx------"));
            }
            if(!Files.isRegularFile(source,LinkOption.NOFOLLOW_LINKS)) return Result.rejected();
            Path input=job.directory.resolve("input.bin");
            try(var in=Files.newInputStream(source); var out=Files.newOutputStream(input)) {
                long total=0; byte[] buffer=new byte[8192]; int read;
                while((read=in.read(buffer,0,(int)Math.min(buffer.length,bytes-total+1)))!=-1) {
                    total+=read; if(total>bytes) return Result.rejected(); out.write(buffer,0,read);
                }
                if(total!=bytes) return Result.rejected();
            }
            Path arguments=job.directory.resolve("java.args");
            Files.writeString(arguments,"-Xmx256m\n-XX:MaxDirectMemorySize=32m\n-XX:ActiveProcessorCount=1\n-XX:-UsePerfData\n"
                    +"-XX:+ExitOnOutOfMemoryError\n-Djava.awt.headless=true\n-cp\n"+quote(classpath)+"\n"
                    +quote(mainClass)+"\n"+quote(input.toString())+"\n"+type+"\n"+bytes+"\n",StandardCharsets.UTF_8);
            Path executable=Path.of(System.getProperty("java.home"),"bin","java.exe");
            if(!Files.exists(executable)) executable=executable.resolveSibling("java");
            var builder=new ProcessBuilder(executable.toString(),"@"+arguments).directory(job.directory.toFile())
                    .redirectError(ProcessBuilder.Redirect.DISCARD);
            builder.environment().clear();
            String systemRoot=System.getenv("SystemRoot"); if(systemRoot!=null) builder.environment().put("SystemRoot",systemRoot);
            builder.environment().put("TEMP",job.directory.toString()); builder.environment().put("TMP",job.directory.toString());
            synchronized(this) {
                if(closed.get()) return Result.unavailable();
                process=builder.start(); running.put(process,job);
            }
            byte[] reply=readReply(process);
            if(reply==null || process.exitValue()!=0 || closed.get()) return Result.unavailable();
            String wire=new String(reply,StandardCharsets.US_ASCII).strip();
            if(wire.equals("REJECTED")) return Result.rejected();
            if(wire.equals("VALID\t"+type)) return new Result(Outcome.VALID,type);
            return Result.unavailable();
        } catch(IOException failure) { return Result.unavailable(); }
        catch(InterruptedException interrupted) { Thread.currentThread().interrupt(); return Result.unavailable(); }
        finally {
            if(process!=null) {
                terminate(process);
                Process owned=process;
                if(process.isAlive()) process.onExit().thenRun(()->{ closeStreams(owned); running.remove(owned); job.finish(); });
                else { closeStreams(process); running.remove(process); job.finish(); }
            } else job.finish();
        }
    }

    private byte[] readReply(Process process) throws IOException,InterruptedException {
        long deadline=System.nanoTime()+timeout.toNanos();
        var reply=new ByteArrayOutputStream(); byte[] buffer=new byte[1024];
        while(true) {
            while(process.getInputStream().available()>0) {
                int read=process.getInputStream().read(buffer);
                if(read<0) break;
                if(reply.size()+read>4096) return null;
                reply.write(buffer,0,read);
            }
            if(!process.isAlive()) return reply.toByteArray();
            if(System.nanoTime()>=deadline) return null;
            process.waitFor(10,TimeUnit.MILLISECONDS);
        }
    }
    private String quote(String value) { return "\""+value.replace("\\","\\\\").replace("\"","\\\"")+"\""; }
    private void closeStreams(Process process) {
        try { process.getInputStream().close(); } catch(IOException ignored) { }
        try { process.getErrorStream().close(); } catch(IOException ignored) { }
        try { process.getOutputStream().close(); } catch(IOException ignored) { }
    }
    private void terminate(Process process) {
        if(!process.isAlive()) return;
        process.descendants().forEach(child->{ if(child.isAlive()) child.destroyForcibly(); });
        process.destroyForcibly();
        boolean interrupted=Thread.interrupted();
        try { process.waitFor(1,TimeUnit.SECONDS); }
        catch(InterruptedException failure) { interrupted=true; }
        finally { if(interrupted) Thread.currentThread().interrupt(); }
    }
    private final class OwnedJob {
        private Path directory;
        private final AtomicBoolean finished=new AtomicBoolean();
        void finish() {
            if(!finished.compareAndSet(false,true)) return;
            boolean interrupted=Thread.interrupted();
            try {
                if(directory!=null) {
                    // Windows can briefly retain a terminated process's working-directory handle.
                    // Retry only these exact owned paths, never recursively delete unknown contents.
                    long deadline=System.nanoTime()+Duration.ofMillis(500).toNanos();
                    while(true) {
                        try {
                            Files.deleteIfExists(directory.resolve("input.bin")); Files.deleteIfExists(directory.resolve("java.args"));
                            Files.deleteIfExists(directory); break;
                        } catch(IOException failure) {
                            if(System.nanoTime()>=deadline) throw failure;
                            try { Thread.sleep(10); } catch(InterruptedException failureToWait) { interrupted=true; }
                        }
                    }
                }
            } catch(IOException failure) { log.warn("Attachment parser owned spool cleanup unavailable ({})",failure.getClass().getSimpleName()); }
            finally { slots.release(); if(interrupted) Thread.currentThread().interrupt(); }
        }
    }
    @Override @PreDestroy public void close() {
        synchronized(this) { closed.set(true); }
        running.forEach((process,job)->{ terminate(process); if(!process.isAlive()) { closeStreams(process); running.remove(process); job.finish(); } });
    }
}
