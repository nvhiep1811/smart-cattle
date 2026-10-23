package com.smartcattle.core_service.domain.attachment.internal;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/** Redis actor limits span farms/instances. Local slots remain held until I/O actually exits. */
@Component
@Slf4j
public class AttachmentConcurrencyGuard implements AutoCloseable {
    private static final long PERMIT_TTL_MS = 180_000;
    private static final DefaultRedisScript<Long> ACQUIRE = new DefaultRedisScript<>("""
            local t=redis.call('TIME'); local now=t[1]*1000+math.floor(t[2]/1000)
            redis.call('ZREMRANGEBYSCORE',KEYS[1],'-inf',now)
            if redis.call('ZCARD',KEYS[1])>=2 then return 0 end
            redis.call('ZADD',KEYS[1],now+tonumber(ARGV[2]),ARGV[1]); redis.call('PEXPIRE',KEYS[1],tonumber(ARGV[2])*2)
            return 1
            """,Long.class);
    private static final DefaultRedisScript<Long> RENEW = new DefaultRedisScript<>("""
            local t=redis.call('TIME'); local now=t[1]*1000+math.floor(t[2]/1000)
            local score=redis.call('ZSCORE',KEYS[1],ARGV[1])
            if not score or tonumber(score)<=now then return 0 end
            redis.call('ZADD',KEYS[1],now+tonumber(ARGV[2]),ARGV[1]); redis.call('PEXPIRE',KEYS[1],tonumber(ARGV[2])*2)
            return 1
            """,Long.class);
    private final StringRedisTemplate redis;
    private final Semaphore uploads = new Semaphore(4);
    private final Semaphore recoveries = new Semaphore(2);
    private final ThreadPoolExecutor uploadIo = executor(4,"attachment-upload-io");
    private final ThreadPoolExecutor recoveryIo = executor(2,"attachment-recovery-io");
    private final ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor(
            task -> new Thread(task,"attachment-permit-renewal"));
    private final AtomicBoolean closed = new AtomicBoolean();
    public AttachmentConcurrencyGuard(StringRedisTemplate redis) { this.redis=redis; }

    public Permit acquireUpload(UUID actor) {
        if (actor == null) throw new AppException(ErrorCode.FORBIDDEN);
        if (closed.get() || !uploads.tryAcquire()) throw new AppException(ErrorCode.TOO_MANY_REQUESTS);
        String key="attachment:upload:"+actor, owner=UUID.randomUUID().toString();
        try {
            if (!Long.valueOf(1).equals(redis.execute(ACQUIRE,List.of(key),owner,Long.toString(PERMIT_TTL_MS)))) {
                throw new AppException(ErrorCode.TOO_MANY_REQUESTS);
            }
            Permit permit = new Permit(key,owner);
            permit.renewal=heartbeat.scheduleAtFixedRate(permit::renewQuietly,30,30,TimeUnit.SECONDS);
            return permit;
        } catch (RuntimeException exception) {
            uploads.release();
            if (exception instanceof AppException app) throw app;
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE,"Attachment concurrency control unavailable");
        }
    }

    public <T> T call(Permit permit, Callable<T> operation, Duration timeout, Runnable abandonedCleanup) {
        try { permit.begin(); }
        catch (RuntimeException exception) { abandonedCleanup.run(); throw exception; }
        return bounded(uploadIo,() -> {
            try { permit.verify(); return operation.call(); }
            finally { try { abandonedCleanup.run(); } finally { permit.end(); } }
        },timeout,() -> { try { abandonedCleanup.run(); } finally { permit.end(); } },() -> {});
    }

    public <T> T recover(Callable<T> operation) {
        return recover(operation,Duration.ofSeconds(120));
    }

    public <T> T recover(Callable<T> operation,Duration timeout) {
        return recover(operation,timeout,() -> {});
    }

    public <T> T recover(Callable<T> operation,Duration timeout,Runnable abortRead) {
        if (closed.get() || !recoveries.tryAcquire()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        return bounded(recoveryIo,() -> {
            try { return operation.call(); } finally { recoveries.release(); }
        },timeout,recoveries::release,abortRead);
    }

    private <T> T bounded(ThreadPoolExecutor executor, Callable<T> operation, Duration timeout,
            Runnable onRejected, Runnable onTimeout) {
        Future<T> future;
        try {
            if (timeout.isZero() || timeout.isNegative()) throw new IllegalArgumentException("I/O deadline elapsed");
            future=executor.submit(operation);
        } catch (RuntimeException exception) { onRejected.run(); throw new AppException(ErrorCode.SERVICE_UNAVAILABLE); }
        try { return future.get(Math.max(1,timeout.toNanos()),TimeUnit.NANOSECONDS); }
        catch (TimeoutException exception) {
            onTimeout.run();
            // Do not cancel a queued Future: its finally owns the permit release. Interrupt running I/O is not proof of remote closure.
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE,"Attachment I/O deadline exceeded");
        } catch (InterruptedException exception) {
            onTimeout.run(); Thread.currentThread().interrupt();
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        } catch (ExecutionException exception) {
            if (exception.getCause() instanceof RuntimeException runtime) throw runtime;
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE,"Attachment I/O unavailable");
        }
    }

    public final class Permit implements AutoCloseable {
        private final String key;
        private final String owner;
        private final AtomicBoolean valid = new AtomicBoolean(true);
        private ScheduledFuture<?> renewal;
        private int busy;
        private boolean closing;
        private boolean released;
        private Permit(String key,String owner) { this.key=key; this.owner=owner; }
        private synchronized void begin() {
            if (closing || !valid.get()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
            busy++;
        }
        private synchronized void end() { busy--; releaseIfIdle(); }
        private void verify() {
            try {
                if (!valid.get() || !Long.valueOf(1).equals(redis.execute(RENEW,List.of(key),owner,Long.toString(PERMIT_TTL_MS)))) {
                    valid.set(false); throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
                }
            } catch (RuntimeException exception) { valid.set(false); throw new AppException(ErrorCode.SERVICE_UNAVAILABLE); }
        }
        private void renewQuietly() {
            try { verify(); } catch (RuntimeException exception) { log.warn("Attachment actor permit renewal unavailable"); }
        }
        @Override public synchronized void close() { closing=true; releaseIfIdle(); }
        private void releaseIfIdle() {
            if (!closing || busy!=0 || released) return;
            released=true;
            if (renewal!=null) renewal.cancel(false);
            try { redis.opsForZSet().remove(key,owner); }
            catch (RuntimeException exception) { log.warn("Attachment actor permit release deferred to TTL"); }
            finally { uploads.release(); }
        }
    }

    private static ThreadPoolExecutor executor(int count,String name) {
        var executor = new ThreadPoolExecutor(count,count,30,TimeUnit.SECONDS,new ArrayBlockingQueue<>(count),
                task -> new Thread(task,name),new ThreadPoolExecutor.AbortPolicy());
        executor.allowCoreThreadTimeOut(true); return executor;
    }
    @Override @PreDestroy public void close() {
        if (!closed.compareAndSet(false,true)) return;
        heartbeat.shutdownNow(); uploadIo.shutdown(); recoveryIo.shutdown();
        try {
            if (!uploadIo.awaitTermination(5,TimeUnit.SECONDS)) log.warn("Attachment upload I/O still terminating; no writer closure inferred");
            if (!recoveryIo.awaitTermination(5,TimeUnit.SECONDS)) log.warn("Attachment recovery I/O still terminating");
        } catch (InterruptedException exception) { Thread.currentThread().interrupt(); }
    }
}
