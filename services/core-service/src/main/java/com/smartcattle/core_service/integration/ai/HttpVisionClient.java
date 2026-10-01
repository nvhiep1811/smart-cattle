package com.smartcattle.core_service.integration.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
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

import static com.smartcattle.core_service.integration.ai.VisionClientException.Reason.*;

/** Internal-only adapter: one invocation, at most one HTTP request, no persistence. */
public final class HttpVisionClient implements VisionClient, AutoCloseable {
    private final VisionProperties properties;
    private final HttpClient http;
    private final ExecutorService executor;
    private final VisionResponseDecoder decoder = new VisionResponseDecoder();
    private final ObjectMapper errorMapper = new ObjectMapper();
    private final Bulkhead bulkhead;
    private final CircuitBreaker circuit;
    private final TimeLimiter limiter;
    private final Object lifecycle = new Object();
    private final Set<CompletableFuture<?>> active = new HashSet<>();
    private final Set<CompletableFuture<VisionResult>> activeResults = new HashSet<>();
    private volatile boolean closed;

    public HttpVisionClient(VisionProperties properties) {
        this(properties, CircuitBreakerConfig.custom().slidingWindowSize(10).minimumNumberOfCalls(5)
            .failureRateThreshold(50).waitDurationInOpenState(Duration.ofSeconds(30))
            .permittedNumberOfCallsInHalfOpenState(1)
            .ignoreExceptions(InvalidVisionInput.class).build());
    }

    HttpVisionClient(VisionProperties properties, CircuitBreakerConfig circuitConfig) {
        this.properties = properties;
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
            throw failure(INVALID_INPUT, AiFailureEvidence.COMPLETE_NO_RESULT);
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
        result.whenComplete((ignored, error) -> {
            bulkhead.onComplete();
            synchronized (lifecycle) { activeResults.remove(result); }
        });
        synchronized (lifecycle) {
            if (closed) {
                result.completeExceptionally(failure(UNAVAILABLE, AiFailureEvidence.NO_DISPATCH));
                return result;
            }
            activeResults.add(result);
            try {
                executor.execute(() -> {
                    try {
                        VisionResult res = circuit.executeCallable(() -> exchange(snapshot, mediaType));
                        result.complete(res);
                    } catch (CallNotPermittedException e) {
                        result.completeExceptionally(failure(CIRCUIT_OPEN, AiFailureEvidence.NO_DISPATCH));
                    } catch (InvalidVisionInput e) {
                        result.completeExceptionally(failure(INVALID_INPUT, AiFailureEvidence.COMPLETE_NO_RESULT));
                    } catch (VisionClientException e) {
                        result.completeExceptionally(e);
                    } catch (Exception e) {
                        result.completeExceptionally(failure(UNAVAILABLE));
                    }
                });
            } catch (RejectedExecutionException e) {
                result.completeExceptionally(failure(closed ? UNAVAILABLE : BUSY, AiFailureEvidence.NO_DISPATCH));
            }
        }
        return result;
    }

    private VisionResult exchange(byte[] image, String mediaType) {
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
                throw failure(INVALID_RESPONSE, AiFailureEvidence.COMPLETE_NO_RESULT);
            }
            try {
                return decoder.decode(response.body());
            } catch (VisionClientException invalid) {
                throw failure(invalid.reason(), AiFailureEvidence.COMPLETE_NO_RESULT);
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
    }

    private void throwStatus(int status, byte[] body) {
        if (status == 400 || status == 413 || status == 415 || status == 422) throw new InvalidVisionInput();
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
                default -> throw failure(UNAVAILABLE, AiFailureEvidence.COMPLETE_NO_RESULT);
            }
        }
        throw failure(status >= 500 ? UNAVAILABLE : INVALID_RESPONSE, AiFailureEvidence.COMPLETE_NO_RESULT);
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
        pendingResults.forEach(result -> result.completeExceptionally(failure(UNAVAILABLE)));
        pendingRequests.forEach(future -> future.cancel(true));
        http.shutdownNow();
        executor.shutdownNow();
    }

    private static VisionClientException failure(VisionClientException.Reason reason) {
        return new VisionClientException(reason);
    }

    private static VisionClientException failure(VisionClientException.Reason reason, AiFailureEvidence evidence) {
        return new VisionClientException(reason, evidence);
    }

    /** Internal marker ignored by the circuit; sanitized at the public port. */
    private static final class InvalidVisionInput extends RuntimeException {}
}
