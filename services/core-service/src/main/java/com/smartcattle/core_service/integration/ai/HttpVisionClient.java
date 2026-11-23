package com.smartcattle.core_service.integration.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.timelimiter.TimeLimiter;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;

import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.smartcattle.core_service.integration.ai.VisionClientException.Reason.*;

/** Internal-only adapter: one invocation, at most one HTTP request, no persistence. */
public final class HttpVisionClient implements VisionClient, AutoCloseable {
    private final VisionProperties properties;
    private final HttpClient http;
    private final ExecutorService executor;
    private final VisionResponseDecoder decoder = new VisionResponseDecoder();
    private final ObjectMapper errorMapper = new ObjectMapper(JsonFactory.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final VisionScopeMetrics scopeMetrics;
    private final Bulkhead bulkhead;
    private final CircuitBreaker circuit;
    private final TimeLimiter limiter;
    private final Object lifecycle = new Object();
    private final Set<CompletableFuture<?>> active = new HashSet<>();
    private final Set<CompletableFuture<VisionResult>> activeResults = new HashSet<>();
    private volatile boolean closed;

    public HttpVisionClient(VisionProperties properties) {
        this(properties, new VisionScopeMetrics(new SimpleMeterRegistry()));
    }

    public HttpVisionClient(VisionProperties properties, VisionScopeMetrics scopeMetrics) {
        this(properties, CircuitBreakerConfig.custom().slidingWindowSize(10).minimumNumberOfCalls(5)
            .failureRateThreshold(50).waitDurationInOpenState(Duration.ofSeconds(30))
            .permittedNumberOfCallsInHalfOpenState(1)
            .ignoreExceptions(InvalidVisionInput.class).build(), scopeMetrics);
    }

    HttpVisionClient(VisionProperties properties, CircuitBreakerConfig circuitConfig) {
        this(properties, circuitConfig, new VisionScopeMetrics(new SimpleMeterRegistry()));
    }

    private HttpVisionClient(VisionProperties properties, CircuitBreakerConfig circuitConfig, VisionScopeMetrics scopeMetrics) {
        this.properties = properties;
        this.scopeMetrics = scopeMetrics;
        executor = new ThreadPoolExecutor(4, 4, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(256),
            Thread.ofPlatform().name("vision-http-", 0).daemon(true).factory(), new ThreadPoolExecutor.AbortPolicy());
        http = HttpClient.newBuilder().connectTimeout(properties.connectTimeout())
            .followRedirects(HttpClient.Redirect.NEVER).version(HttpClient.Version.HTTP_1_1).build();
        bulkhead = Bulkhead.of("vision", BulkheadConfig.custom().maxConcurrentCalls(properties.maxConcurrentCalls())
            .maxWaitDuration(Duration.ZERO).build());
        circuit = CircuitBreaker.of("vision", circuitConfig);
        limiter = TimeLimiter.of(TimeLimiterConfig.custom().timeoutDuration(properties.requestTimeout())
            .cancelRunningFuture(true).build());
    }

    @Override public VisionResult diagnose(byte[] image, String mediaType) {
        if (closed) throw failure(UNAVAILABLE, AiFailureEvidence.NO_DISPATCH);
        if (!properties.enabled()) throw failure(NOT_CONFIGURED, AiFailureEvidence.NO_DISPATCH);
        if (image == null || image.length == 0 || image.length > 10485760
            || !("image/jpeg".equals(mediaType) || "image/png".equals(mediaType))) {
            throw failure(INVALID_INPUT, AiFailureEvidence.NO_DISPATCH);
        }
        if (!bulkhead.tryAcquirePermission()) throw failure(BUSY, AiFailureEvidence.NO_DISPATCH);
        try {
            byte[] snapshot = image.clone();
            return circuit.executeCallable(() -> exchange(snapshot, mediaType));
        } catch (CallNotPermittedException e) {
            throw failure(CIRCUIT_OPEN, AiFailureEvidence.NO_DISPATCH);
        } catch (InvalidVisionInput e) {
            throw failure(e.reason, AiFailureEvidence.COMPLETE_NO_RESULT);
        } catch (VisionClientException e) {
            throw e;
        } catch (Exception e) {
            throw failure(UNAVAILABLE);
        } finally {
            bulkhead.onComplete();
        }
    }

    @Override public CompletableFuture<VisionResult> diagnoseAsync(byte[] image, String mediaType) {
        if (closed) return CompletableFuture.failedFuture(failure(UNAVAILABLE, AiFailureEvidence.NO_DISPATCH));
        if (!properties.enabled()) return CompletableFuture.failedFuture(failure(NOT_CONFIGURED, AiFailureEvidence.NO_DISPATCH));
        if (image == null || image.length == 0 || image.length > 10485760
            || !("image/jpeg".equals(mediaType) || "image/png".equals(mediaType))) {
            return CompletableFuture.failedFuture(failure(INVALID_INPUT, AiFailureEvidence.NO_DISPATCH));
        }
        if (!bulkhead.tryAcquirePermission()) return CompletableFuture.failedFuture(failure(BUSY, AiFailureEvidence.NO_DISPATCH));

        byte[] snapshot = image.clone();
        CompletableFuture<VisionResult> result = new CompletableFuture<>();
        AtomicBoolean released = new AtomicBoolean();
        Runnable releaseSlot = () -> {
            if (released.compareAndSet(false, true)) {
                bulkhead.onComplete();
                synchronized (lifecycle) { activeResults.remove(result); }
            }
        };
        QueuedVisionTask task = new QueuedVisionTask(result, snapshot, mediaType, releaseSlot);
        synchronized (lifecycle) {
            if (closed) {
                releaseSlot.run();
                result.completeExceptionally(failure(UNAVAILABLE, AiFailureEvidence.NO_DISPATCH));
                return result;
            }
            activeResults.add(result);
            try {
                executor.execute(task);
            } catch (RejectedExecutionException e) {
                releaseSlot.run();
                result.completeExceptionally(failure(closed ? UNAVAILABLE : BUSY, AiFailureEvidence.NO_DISPATCH));
            }
        }
        return result;
    }

    private VisionResult exchange(byte[] image, String mediaType) {
        long started = System.nanoTime();
        String decision = "UNKNOWN";
        try {
            String boundary = "vision-" + UUID.randomUUID();
            byte[] prefix = ("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"image\"\r\n"
                + "Content-Type: " + mediaType + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
            byte[] suffix = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII);
            HttpRequest request;
            try {
                request = HttpRequest.newBuilder(properties.baseUrl().resolve("/api/v1/ai/diagnose"))
                    .timeout(properties.requestTimeout()).header("X-Service-Token", properties.serviceToken())
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArrays(List.of(prefix, image, suffix))).build();
            } catch (RuntimeException e) {
                throw failure(NOT_CONFIGURED, AiFailureEvidence.NO_DISPATCH);
            }
            CompletableFuture<HttpResponse<byte[]>> future;
            synchronized (lifecycle) {
                if (closed) throw failure(UNAVAILABLE, AiFailureEvidence.NO_DISPATCH);
                future = http.sendAsync(request, info -> new BoundedVisionBody(properties.maxResponseBytes(),
                    info.headers().firstValueAsLong("Content-Length").orElse(0) > properties.maxResponseBytes()));
                active.add(future);
            }
            try {
                HttpResponse<byte[]> response = limiter.executeFutureSupplier(() -> future);
                int status = response.statusCode();
                if (status != 200) throwStatus(status, response.body());
                String mime = response.headers().firstValue("Content-Type").orElse("").split(";",2)[0].trim();
                if (!"application/json".equalsIgnoreCase(mime)) {
                    throw failure(INVALID_RESPONSE);
                }
                try {
                    VisionResult result = decoder.decode(response.body());
                    if (properties.requireInputGate() && result.inputAssessment().status() != VisionInputAssessment.Status.ACCEPTED) {
                        throw failure(INVALID_RESPONSE);
                    }
                    decision = result.inputAssessment().status().name();
                    return result;
                } catch (VisionClientException invalid) {
                    throw failure(invalid.reason());
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw failure(UNAVAILABLE);
            } catch (Exception e) {
                Throwable cause = e;
                while ((cause instanceof ExecutionException || cause instanceof CompletionException)
                    && cause.getCause() != null) cause = cause.getCause();
                if (cause instanceof InvalidVisionInput input) throw input;
                if (cause instanceof VisionClientException known) throw known;
                if (cause instanceof TimeoutException || cause instanceof HttpTimeoutException) throw failure(TIMEOUT);
                // The HTTP client can wrap a body-subscriber rejection in IOException.
                for (Throwable nested = cause.getCause(); nested != null; nested = nested.getCause()) {
                    if (nested instanceof VisionClientException known) throw known;
                }
                throw failure(UNAVAILABLE);
            } finally {
                future.cancel(true);
                synchronized (lifecycle) { active.remove(future); }
            }
        } catch (InvalidVisionInput input) {
            decision = input.reason.name();
            throw input;
        } finally {
            scopeMetrics.record(decision, properties.requireInputGate(), Duration.ofNanos(System.nanoTime() - started));
        }
    }

    private void throwStatus(int status, byte[] body) {
        if (status == 400 || status == 413 || status == 415) throw new InvalidVisionInput(INVALID_INPUT);
        if (status == 422) {
            String code = decoder.decodeErrorCode(body);
            switch (code) {
                case "IMAGE_OUT_OF_SCOPE" -> throw new InvalidVisionInput(IMAGE_OUT_OF_SCOPE);
                case "IMAGE_SCOPE_UNCERTAIN" -> throw new InvalidVisionInput(IMAGE_SCOPE_UNCERTAIN);
                case "INVALID_REQUEST" -> throw new InvalidVisionInput(INVALID_INPUT);
                default -> throw failure(INVALID_RESPONSE);
            }
        }
        if (status == 401 || status == 403) throw failure(UPSTREAM_AUTH_FAILED, AiFailureEvidence.COMPLETE_NO_RESULT);
        if (status == 429) throw failure(BUSY, AiFailureEvidence.COMPLETE_NO_RESULT);
        if (status == 503) {
            String code = "";
            try {
                var root = errorMapper.readTree(body);
                if (root != null && root.path("code").isTextual()) code = root.path("code").textValue();
            } catch (Exception ignored) { /* Status-based fallback, never upstream details. */ }
            switch (code) {
                case "MODEL_NOT_READY" -> throw failure(MODEL_NOT_READY, AiFailureEvidence.COMPLETE_NO_RESULT);
                case "SERVICE_NOT_CONFIGURED" -> throw failure(UPSTREAM_NOT_CONFIGURED, AiFailureEvidence.COMPLETE_NO_RESULT);
                case "SERVICE_BUSY" -> throw failure(BUSY, AiFailureEvidence.COMPLETE_NO_RESULT);
                case "INPUT_GATE_NOT_READY" -> {
                    if (!"INPUT_GATE_NOT_READY".equals(decoder.decodeErrorCode(body))) throw failure(INVALID_RESPONSE);
                    throw failure(INPUT_GATE_NOT_READY, AiFailureEvidence.COMPLETE_NO_RESULT);
                }
                default -> throw failure(UNAVAILABLE);
            }
        }
        throw failure(status >= 500 ? UNAVAILABLE : INVALID_RESPONSE);
    }

    @Override public void close() {
        Set<CompletableFuture<VisionResult>> pendingResults;
        Set<CompletableFuture<?>> pendingRequests;
        synchronized (lifecycle) {
            if (closed) return;
            closed = true;
            pendingResults = new HashSet<>(activeResults);
            pendingRequests = new HashSet<>(active);
        }
        pendingRequests.forEach(future -> future.cancel(true));
        http.shutdownNow();
        for (Runnable queued : executor.shutdownNow()) {
            if (queued instanceof QueuedVisionTask task) {
                task.cancelOnShutdown();
            }
        }
        pendingResults.forEach(result -> result.completeExceptionally(failure(UNAVAILABLE)));
    }

    private final class QueuedVisionTask implements Runnable {
        private final CompletableFuture<VisionResult> result;
        private final byte[] snapshot;
        private final String mediaType;
        private final Runnable releaseSlot;

        QueuedVisionTask(CompletableFuture<VisionResult> result, byte[] snapshot, String mediaType, Runnable releaseSlot) {
            this.result = result;
            this.snapshot = snapshot;
            this.mediaType = mediaType;
            this.releaseSlot = releaseSlot;
        }

        @Override public void run() {
            VisionResult completed = null;
            Throwable error = null;
            try {
                if (closed) {
                    error = failure(UNAVAILABLE, AiFailureEvidence.NO_DISPATCH);
                } else if (!result.isCancelled()) {
                    completed = circuit.executeCallable(() -> exchange(snapshot, mediaType));
                }
            } catch (CallNotPermittedException e) {
                error = failure(CIRCUIT_OPEN, AiFailureEvidence.NO_DISPATCH);
            } catch (InvalidVisionInput e) {
                error = failure(e.reason, AiFailureEvidence.COMPLETE_NO_RESULT);
            } catch (VisionClientException e) {
                error = e;
            } catch (Exception e) {
                error = failure(UNAVAILABLE);
            } catch (Throwable t) {
                error = failure(UNAVAILABLE);
                if (t instanceof Error err) {
                    throw err;
                }
            } finally {
                // Release bulkhead capacity before publishing future completion so resumed callers never hit spurious BUSY.
                releaseSlot.run();
                if (error != null) {
                    result.completeExceptionally(error);
                } else if (completed != null) {
                    result.complete(completed);
                }
            }
        }

        void cancelOnShutdown() {
            releaseSlot.run();
            result.completeExceptionally(failure(UNAVAILABLE, AiFailureEvidence.NO_DISPATCH));
        }
    }

    private static VisionClientException failure(VisionClientException.Reason reason) {
        return new VisionClientException(reason);
    }

    private static VisionClientException failure(VisionClientException.Reason reason, AiFailureEvidence evidence) {
        return new VisionClientException(reason, evidence);
    }

    /** Internal marker ignored by the circuit; sanitized at the public port. */
    private static final class InvalidVisionInput extends RuntimeException {
        private final VisionClientException.Reason reason;
        InvalidVisionInput(VisionClientException.Reason reason) { this.reason = reason; }
    }
}
