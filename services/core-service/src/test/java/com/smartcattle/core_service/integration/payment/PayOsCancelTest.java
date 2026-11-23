package com.smartcattle.core_service.integration.payment;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The cancel call is a request to the provider, never evidence: only success or an unknown outcome come back. */
class PayOsCancelTest {
    private HttpServer server;
    private ExecutorService serverExecutor;
    private String response = "{\"code\":\"00\",\"desc\":\"success\",\"data\":{\"orderCode\":123,\"status\":\"CANCELLED\"}}";
    private int status = 200;
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicReference<String> request = new AtomicReference<>();

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serverExecutor = Executors.newFixedThreadPool(2);
        server.setExecutor(serverExecutor);
        server.createContext("/", exchange -> {
            calls.incrementAndGet();
            request.set(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " "
                    + exchange.getRequestHeaders().getFirst("x-client-id") + " "
                    + exchange.getRequestHeaders().getFirst("x-api-key") + " "
                    + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (var body = exchange.getResponseBody()) { body.write(bytes); }
            exchange.close();
        });
        server.start();
    }

    @AfterEach void stop() throws Exception {
        server.stop(0);
        serverExecutor.shutdownNow();
        assertThat(serverExecutor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
    }

    private PayOsSettings settings(boolean enabled) {
        return new PayOsSettings(enabled, URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                "test-client", "test-api", "test-checksum", Duration.ofSeconds(2));
    }

    @Test void postsCancelForTheOrderCodeWithCredentials() {
        try (var client = new HttpPayOsClient(settings(true))) {
            assertThatCode(() -> client.cancel(123, 10000)).doesNotThrowAnyException();
        }
        assertThat(request.get()).isEqualTo(
                "POST /v2/payment-requests/123/cancel test-client test-api {\"cancellationReason\":\"Owner cancelled\"}");
    }

    @Test void providerRefusalOrHttpErrorIsAnUnknownOutcome() {
        response = "{\"code\":\"101\",\"desc\":\"Payment request already paid\",\"data\":null}";
        try (var client = new HttpPayOsClient(settings(true))) {
            assertThatThrownBy(() -> client.cancel(123, 10000)).isInstanceOf(PayOsClientException.class);
        }
        status = 500;
        try (var client = new HttpPayOsClient(settings(true))) {
            assertThatThrownBy(() -> client.cancel(123, 10000)).isInstanceOf(PayOsClientException.class);
        }
    }

    @Test void disabledInvalidOrInsideTransactionMakesNoRequest() {
        try (var client = new HttpPayOsClient(settings(false))) {
            assertThatThrownBy(() -> client.cancel(123, 10000)).isInstanceOf(PayOsClientException.class);
        }
        try (var client = new HttpPayOsClient(settings(true))) {
            assertThatThrownBy(() -> client.cancel(0, 10000)).isInstanceOf(PayOsClientException.class);
            TransactionSynchronizationManager.setActualTransactionActive(true);
            try {
                assertThatThrownBy(() -> client.cancel(123, 10000)).isInstanceOf(IllegalStateException.class);
            } finally { TransactionSynchronizationManager.setActualTransactionActive(false); }
        }
        assertThat(calls.get()).isZero();
    }
}
