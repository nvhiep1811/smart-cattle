package com.smartcattle.core_service.domain.sync.session;

import com.smartcattle.core_service.domain.farm.api.MembershipSessionRevokedEvent;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Coordinates real-time SSE session revocation signals across instances via Redis Pub/Sub.
 * Keeps emitters bounded per user+farm, rotates connections every 5 minutes, and sends light
 * comment heartbeats so Android OkHttp and iOS NSURLSession flush chunks immediately.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class SyncSessionEventBroker {
    static final String REDIS_CHANNEL = "smartcattle:sync:session-revoked";
    private static final long EMITTER_TIMEOUT_MS = Duration.ofMinutes(5).toMillis();
    private static final int MAX_EMITTERS_PER_KEY = 5;

    private final StringRedisTemplate redis;
    private final Map<String, CopyOnWriteArrayList<SseEmitter>> streams = new ConcurrentHashMap<>();

    SseEmitter subscribe(UUID userId, UUID farmId) {
        String key = keyOf(userId, farmId);
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
        var list = streams.computeIfAbsent(key, ignored -> new CopyOnWriteArrayList<>());
        while (list.size() >= MAX_EMITTERS_PER_KEY) {
            SseEmitter oldest = list.removeFirst();
            oldest.complete();
        }
        list.add(emitter);

        Runnable remove = () -> removeEmitter(key, emitter);
        emitter.onCompletion(remove);
        emitter.onTimeout(() -> {
            remove.run();
            emitter.complete();
        });
        emitter.onError(ignored -> remove.run());

        // Immediate SSE comment flushes response headers so mobile HTTP clients leave buffering right away.
        try {
            emitter.send(SseEmitter.event().comment("connected"));
        } catch (IOException | IllegalStateException e) {
            remove.run();
            emitter.complete();
        }
        return emitter;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void onSessionRevoked(MembershipSessionRevokedEvent event) {
        String key = keyOf(event.userId(), event.farmId());
        try {
            redis.convertAndSend(REDIS_CHANNEL, key);
        } catch (RuntimeException e) {
            log.warn("Redis Pub/Sub unavailable for session revocation broadcast; falling back to local dispatch", e);
            dispatchRevoked(key);
        }
    }

    void onRedisMessage(String payload) {
        if (payload == null || payload.isBlank()) return;
        dispatchRevoked(payload.strip());
    }

    void dispatchRevoked(String key) {
        var list = streams.remove(key);
        if (list == null || list.isEmpty()) return;
        String farmId = extractFarmId(key);
        String json = "{\"farmId\":\"" + farmId + "\"}";
        for (SseEmitter emitter : List.copyOf(list)) {
            try {
                emitter.send(SseEmitter.event().name("session_revoked").data(json));
            } catch (IOException | IllegalStateException ignored) {
                // Client already disconnected.
            } finally {
                try {
                    emitter.complete();
                } catch (RuntimeException ignored) {
                    // Already completed.
                }
            }
        }
    }

    @Scheduled(fixedDelay = 25_000)
    void heartbeat() {
        streams.forEach((key, list) -> {
            for (SseEmitter emitter : List.copyOf(list)) {
                try {
                    emitter.send(SseEmitter.event().comment("ping"));
                } catch (IOException | IllegalStateException e) {
                    removeEmitter(key, emitter);
                }
            }
        });
    }

    private void removeEmitter(String key, SseEmitter emitter) {
        streams.computeIfPresent(key, (k, list) -> {
            list.remove(emitter);
            return list.isEmpty() ? null : list;
        });
    }

    private static String keyOf(UUID userId, UUID farmId) {
        return userId + ":" + farmId;
    }

    private static String extractFarmId(String key) {
        int sep = key.indexOf(':');
        return sep >= 0 && sep + 1 < key.length() ? key.substring(sep + 1) : "";
    }
}
