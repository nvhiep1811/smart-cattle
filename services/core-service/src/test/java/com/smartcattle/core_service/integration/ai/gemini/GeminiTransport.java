package com.smartcattle.core_service.integration.ai.gemini;

// Historical characterization fixture, excluded from production artifacts.

import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.function.Function;

/** One provider client, admission limit and exchange lifecycle for all semantic adapters. */
public final class GeminiTransport implements AutoCloseable {
    private final HttpClient http;
    private final GeminiHttpExchange exchange;
    private final GeminiCallGuard guard;
    private final URI endpoint;
    private final String apiKey;
    private final String model;
    private final Duration requestTimeout;
    private final boolean ownsClient;
    private volatile boolean closed;

    public GeminiTransport(HttpClient http, URI endpoint, String apiKey, String model,
                           Duration requestTimeout, int maxConcurrentCalls, boolean ownsClient) {
        this.http = Objects.requireNonNull(http);
        this.endpoint = endpoint;
        this.apiKey = apiKey;
        this.model = model;
        this.requestTimeout = boundedTimeout(requestTimeout);
        this.ownsClient = ownsClient;
        this.guard = new GeminiCallGuard(maxConcurrentCalls);
        this.exchange = new GeminiHttpExchange(http);
    }

    public static GeminiTransport create(String apiKey, String model, Duration connectTimeout,
                                         Duration requestTimeout, int maxConcurrentCalls) {
        boundedTimeout(connectTimeout);
        boundedTimeout(requestTimeout);
        if (connectTimeout.compareTo(requestTimeout) > 0 || maxConcurrentCalls < 1)
            throw new IllegalArgumentException("Invalid Gemini transport limits");
        String pathModel = validModel(model) ? model : "unconfigured";
        return new GeminiTransport(HttpClient.newBuilder().connectTimeout(connectTimeout).build(),
                URI.create("https://generativelanguage.googleapis.com/v1beta/models/" + pathModel + ":generateContent"),
                apiKey, model, requestTimeout, maxConcurrentCalls, true);
    }

    public boolean isConfigured() {
        return !closed && apiKey != null && !apiKey.isBlank() && validModel(model);
    }

    public <T> T generate(String payload, int maxBodyBytes, Function<String, T> decode) {
        if (!isConfigured()) throw unavailable(AiFailureEvidence.NO_DISPATCH);
        if (maxBodyBytes < 1 || maxBodyBytes > 65536) throw new IllegalArgumentException("Invalid Gemini body limit");
        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(endpoint).timeout(requestTimeout)
                    .header("Content-Type", "application/json").header("x-goog-api-key", apiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8)).build();
        } catch (RuntimeException invalidConfiguration) {
            throw unavailable(AiFailureEvidence.NO_DISPATCH);
        }
        return guard.execute(() -> {
            var response = exchange.send(request, maxBodyBytes);
            if (response.statusCode() != 200) throw unavailable(AiFailureEvidence.COMPLETE_NO_RESULT);
            return decode.apply(new String(response.body(), StandardCharsets.UTF_8));
        });
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        exchange.close();
        // Never wait indefinitely for a stalled provider body during application shutdown.
        if (ownsClient) {
            http.shutdownNow();
            try {
                http.awaitTermination(Duration.ofSeconds(1));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static boolean validModel(String model) {
        return model != null && model.matches("[A-Za-z0-9._-]{1,80}");
    }

    private static Duration boundedTimeout(Duration timeout) {
        if (timeout == null || timeout.isZero() || timeout.isNegative() || timeout.compareTo(Duration.ofSeconds(10)) > 0)
            throw new IllegalArgumentException("Gemini timeouts must be positive and at most ten seconds");
        return timeout;
    }

    private static AiProviderFailure unavailable(AiFailureEvidence evidence) {
        return new AiProviderFailure(ErrorCode.SERVICE_UNAVAILABLE, "Agent provider is unavailable", evidence);
    }
}
