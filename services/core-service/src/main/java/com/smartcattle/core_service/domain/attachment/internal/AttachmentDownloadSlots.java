package com.smartcattle.core_service.domain.attachment.internal;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/** Local slot remains owned until stream I/O actually exits; a deadline is not proof of exit. */
@Component
@Slf4j
class AttachmentDownloadSlots implements AutoCloseable {
    private final StringRedisTemplate redis;
    private final Semaphore slots=new Semaphore(8);
    private final AtomicBoolean closed=new AtomicBoolean();
    private final ScheduledExecutorService heartbeat=Executors.newSingleThreadScheduledExecutor(r->new Thread(r,"attachment-download-permits"));
    private static final DefaultRedisScript<Long> ACQUIRE=new DefaultRedisScript<>("""
            local t=redis.call('TIME'); local now=t[1]*1000+math.floor(t[2]/1000)
            redis.call('ZREMRANGEBYSCORE',KEYS[1],'-inf',now)
            if redis.call('ZCARD',KEYS[1])>=2 then return 0 end
            redis.call('ZADD',KEYS[1],now+180000,ARGV[1]); redis.call('PEXPIRE',KEYS[1],360000); return 1
            """,Long.class);
    private static final DefaultRedisScript<Long> RENEW=new DefaultRedisScript<>("""
            local t=redis.call('TIME'); local now=t[1]*1000+math.floor(t[2]/1000)
            local score=redis.call('ZSCORE',KEYS[1],ARGV[1]); if not score or tonumber(score)<=now then return 0 end
            redis.call('ZADD',KEYS[1],now+180000,ARGV[1]); redis.call('PEXPIRE',KEYS[1],360000); return 1
            """,Long.class);
    AttachmentDownloadSlots(StringRedisTemplate redis) { this.redis=redis; }
    Permit acquire(UUID actor) {
        if(actor==null) throw new AppException(ErrorCode.FORBIDDEN);
        if(closed.get() || !slots.tryAcquire()) throw new AppException(ErrorCode.TOO_MANY_REQUESTS);
        String key="attachment:download:"+actor,token=UUID.randomUUID().toString();
        boolean acquired=false;
        try {
            if(!Long.valueOf(1).equals(redis.execute(ACQUIRE,List.of(key),token))) throw new AppException(ErrorCode.TOO_MANY_REQUESTS);
            acquired=true; return new Permit(key,token);
        } catch(RuntimeException failure) {
            if(acquired) try { redis.opsForZSet().remove(key,token); } catch(RuntimeException ignored) { /* TTL retains ownership. */ }
            slots.release();
            if(failure instanceof AppException app) throw app;
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        }
    }
    final class Permit implements AutoCloseable {
        private final String key,token;
        private final AtomicBoolean valid=new AtomicBoolean(true),released=new AtomicBoolean();
        private final ScheduledFuture<?> renewal;
        private Permit(String key,String token) {
            this.key=key;this.token=token;
            renewal=heartbeat.scheduleAtFixedRate(()->{
                try { if(!Long.valueOf(1).equals(redis.execute(RENEW,List.of(key),token))) valid.set(false); }
                catch(RuntimeException unavailable) { valid.set(false); }
            },30,30,TimeUnit.SECONDS);
        }
        void verify() { if(released.get() || !valid.get()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE); }
        @Override public void close() {
            if(!released.compareAndSet(false,true)) return;
            renewal.cancel(false);
            try { redis.opsForZSet().remove(key,token); }
            catch(RuntimeException unavailable) { log.warn("Attachment download permit retained until TTL"); }
            finally { slots.release(); }
        }
    }
    @Override @PreDestroy public void close() { if(closed.compareAndSet(false,true)) heartbeat.shutdownNow(); }
}
