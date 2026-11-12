package com.smartcattle.core_service.integration.ai.gemini;

// Historical characterization fixture, excluded from production artifacts.

import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Bounds the complete exchange, including a response body stalled after headers. */
public final class GeminiHttpExchange implements AutoCloseable {
    private final HttpClient http;
    private final Set<CompletableFuture<HttpResponse<byte[]>>> active = new HashSet<>();
    private boolean closed;

    public GeminiHttpExchange(HttpClient http) { this.http = http; }

    public HttpResponse<byte[]> send(HttpRequest request, int maxBodyBytes) {
        CompletableFuture<HttpResponse<byte[]>> pending;
        synchronized (this) {
            if (closed) throw new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE,
                    "Agent provider is closed", AiFailureEvidence.NO_DISPATCH);
            try {
                pending = http.sendAsync(request,
                        info -> new GeminiBoundedBody(maxBodyBytes,
                                info.headers().firstValueAsLong("Content-Length").orElse(0) > maxBodyBytes));
                active.add(pending);
            } catch (RuntimeException exception) {
                // A generic client exception is not proof that nothing was sent.
                throw new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE,
                        "Agent planner is temporarily unavailable", AiFailureEvidence.UNKNOWN);
            }
        }
        try {
            long timeoutNanos = request.timeout().orElse(Duration.ofSeconds(10)).toNanos();
            return pending.get(timeoutNanos, TimeUnit.NANOSECONDS);
        } catch (TimeoutException exception) {
            pending.cancel(true);
            throw new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE, "Agent planner timed out",
                    AiFailureEvidence.UNKNOWN);
        } catch (InterruptedException exception) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE, "Agent planner interrupted",
                    AiFailureEvidence.UNKNOWN);
        } catch (ExecutionException | RuntimeException exception) {
            pending.cancel(true);
            throw new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE,
                    "Agent planner is temporarily unavailable", AiFailureEvidence.UNKNOWN);
        } finally {
            synchronized (this) { active.remove(pending); }
        }
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        for (CompletableFuture<?> pending : active) pending.cancel(true);
        active.clear();
    }
}
