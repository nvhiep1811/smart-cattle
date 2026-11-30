package com.smartcattle.core_service.integration.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutionException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HttpPayOsClientTest {
    private static final String RESPONSE = """
        {"code":"00","desc":"success","data":{"accountName":"TEST","accountNumber":"123456",
        "amount":10000,"bin":"970422","checkoutUrl":"https://pay.payos.vn/web/abc123","currency":"VND",
        "description":"SMARTCATT","orderCode":123,"paymentLinkId":"abc123","qrCode":"qr-test","status":"PENDING"},
        "signature":"4dbc6e59539cfdff81bbc7633bcb907f6f510cdedf02cd86cb3956fa570f24fd"}
        """;
    private final ObjectMapper json = new ObjectMapper();
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicReference<JsonNode> received = new AtomicReference<>();
    private final AtomicReference<String> credentials = new AtomicReference<>();
    private String response = RESPONSE;
    private int status = 200;
    private long delayMillis;
    private CountDownLatch bodyGate;
    private CountDownLatch headersSent;
    private ExecutorService serverExecutor;
    private HttpServer server;

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serverExecutor = Executors.newFixedThreadPool(2);
        server.setExecutor(serverExecutor);
        server.createContext("/v2/payment-requests", exchange -> {
            calls.incrementAndGet();
            credentials.set(exchange.getRequestHeaders().getFirst("x-client-id") + ":"
                    + exchange.getRequestHeaders().getFirst("x-api-key"));
            received.set(json.readTree(exchange.getRequestBody()));
            if (delayMillis > 0) {
                try { Thread.sleep(delayMillis); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            }
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.getResponseHeaders().set("Location", "/v2/payment-requests");
            exchange.sendResponseHeaders(status, body.length);
            if (headersSent != null) headersSent.countDown();
            if (bodyGate != null) {
                try { bodyGate.await(10, TimeUnit.SECONDS); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            }
            try (var output = exchange.getResponseBody()) { output.write(body); }
            exchange.close();
        });
        server.start();
    }

    @AfterEach void stop() throws Exception {
        if (bodyGate != null) bodyGate.countDown();
        if (server != null) server.stop(0);
        if (serverExecutor != null) {
            serverExecutor.shutdownNow();
            assertThat(serverExecutor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    private PayOsSettings settings() {
        return new PayOsSettings(true, URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                "test-client", "test-api", "test-checksum", Duration.ofSeconds(2));
    }

    private PayOsClient.CreateLink request() {
        return new PayOsClient.CreateLink(123, 10000, "SMARTCATT", URI.create("https://app.example/cancel"),
                URI.create("https://app.example/return"), Instant.ofEpochSecond(2000000000));
    }

    @Test void createsSignedLinkAndChecksProviderBindingWithoutSendingCustomerData() {
        try (var client = new HttpPayOsClient(settings())) {
            assertThatCode(() -> {
                var result = client.create(request());
                assertThat(result.orderCode()).isEqualTo(123);
                assertThat(result.amount()).isEqualTo(10000);
                assertThat(result.checkoutUrl()).isEqualTo(URI.create("https://pay.payos.vn/web/abc123"));
                assertThat(result.qrCode()).isEqualTo("qr-test");
            }).doesNotThrowAnyException();
            assertThat(calls.get()).isEqualTo(1);
            assertThat(credentials.get()).isEqualTo("test-client:test-api");
            assertThat(received.get().path("signature").asText())
                    .isEqualTo("e4162be57d2034e2e0ac465fbd74f8623e876f5e34d439e14249b1dd218786a6");
            assertThat(received.get().path("expiredAt").asLong()).isEqualTo(2000000000);
            assertThat(received.get().size()).isEqualTo(7);
        }
    }

    @ParameterizedTest @ValueSource(ints = {301, 307, 400, 401, 429, 500, 503})
    void nonSuccessIsUnknownAndNeverAutomaticallyRetried(int code) {
        status = code;
        response = "secret-upstream-error";
        try (var client = new HttpPayOsClient(settings())) {
            assertThatThrownBy(() -> client.create(request())).isInstanceOfSatisfying(PayOsClientException.class,
                    error -> assertThat(error.reason()).isEqualTo(PayOsClientException.Reason.UNKNOWN_OUTCOME))
                    .hasMessageNotContaining("secret-upstream-error");
            assertThat(calls.get()).isEqualTo(1);
        }
    }

    @ParameterizedTest @ValueSource(strings = {"tampered", "missing", "business-error", "oversized", "malformed"})
    void rejectsUntrustedResponse(String kind) {
        response = switch (kind) {
            case "tampered" -> RESPONSE.replace("10000", "9999");
            case "missing" -> RESPONSE.replace("\"signature\"", "\"other\"");
            case "business-error" -> RESPONSE.replace("\"00\"", "\"01\"");
            case "oversized" -> "x".repeat(70000);
            default -> "not-json";
        };
        try (var client = new HttpPayOsClient(settings())) {
            assertThatThrownBy(() -> client.create(request())).isInstanceOfSatisfying(PayOsClientException.class,
                    error -> assertThat(error.reason()).isEqualTo(PayOsClientException.Reason.UNKNOWN_OUTCOME));
            assertThat(calls.get()).isEqualTo(1);
        }
    }

    @Test void disabledAndClosedClientsMakeNoRequest() {
        var configured = settings();
        try (var client = new HttpPayOsClient(new PayOsSettings(false, configured.baseUrl(), null, null, null, configured.timeout()))) {
            assertThatThrownBy(() -> client.create(request())).isInstanceOfSatisfying(PayOsClientException.class,
                    error -> assertThat(error.reason()).isEqualTo(PayOsClientException.Reason.DISABLED));
        }
        var closed = new HttpPayOsClient(configured);
        closed.close();
        assertThatThrownBy(() -> closed.create(request())).isInstanceOf(PayOsClientException.class);
        assertThat(calls.get()).isZero();
        assertThat(configured.toString()).doesNotContain("test-client", "test-api", "test-checksum");
    }

    @Test void preventsNetworkCallInsideDatabaseTransaction() {
        try (var client = new HttpPayOsClient(settings())) {
            TransactionSynchronizationManager.setActualTransactionActive(true);
            try {
                assertThatThrownBy(() -> client.create(request())).isInstanceOf(IllegalStateException.class);
            } finally { TransactionSynchronizationManager.setActualTransactionActive(false); }
            assertThat(calls.get()).isZero();
        }
    }

    @Test void timesOutWithUnknownOutcomeWithoutRetry() {
        delayMillis = 500;
        var configured = settings();
        try (var client = new HttpPayOsClient(new PayOsSettings(true, configured.baseUrl(), configured.clientId(),
                configured.apiKey(), configured.checksumKey(), Duration.ofMillis(150)))) {
            assertThatThrownBy(() -> client.create(request())).isInstanceOfSatisfying(PayOsClientException.class,
                    error -> assertThat(error.reason()).isEqualTo(PayOsClientException.Reason.UNKNOWN_OUTCOME));
            assertThat(calls.get()).isLessThanOrEqualTo(1);
        }
    }

    @Test void rejectsInvalidMoneyBeforeSending() {
        var valid = request();
        try (var client = new HttpPayOsClient(settings())) {
            assertThatThrownBy(() -> client.create(new PayOsClient.CreateLink(123, 0, valid.description(),
                    valid.cancelUrl(), valid.returnUrl(), valid.expiresAt())))
                    .isInstanceOfSatisfying(PayOsClientException.class,
                            error -> assertThat(error.reason()).isEqualTo(PayOsClientException.Reason.INVALID_INPUT));
            assertThatThrownBy(() -> client.create(new PayOsClient.CreateLink(123, 10000, "SmartCattle Description 26",
                    valid.cancelUrl(), valid.returnUrl(), valid.expiresAt())))
                    .isInstanceOfSatisfying(PayOsClientException.class,
                            error -> assertThat(error.reason()).isEqualTo(PayOsClientException.Reason.INVALID_INPUT));
            assertThat(calls.get()).isZero();
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "amount|10000|9999|f413faed2a77d6dec2fc64f28656f6614c6c928521b7b43595bd8c5179a4e007",
        "orderCode|123|124|3dde2dea967f690efb534c4f04bd532432e75e6f6ff46d3c91042d1cd2dc7abb",
        "currency|VND|USD|0ffe91b6058009ea40b49df529b0cddb922b95a33017c8359978c5e8797dabe8",
        "status|PENDING|PAID|ea56fdcfdbad126bd75519af16d62dc1682547bff1de80e9b7edfb9c07c0aa69",
        "checkoutUrl|https://pay.payos.vn/web/abc123|https://evil.example/web/abc123|9c73ea952e66ae3419cace68137685242ce7d9a3a6463700bd2eab314c851dae",
        "paymentLinkId|abc123|other|6312e905bc8e70d5dc1a7adc29f478d852178f53740b93d197f8d8ae04a82386"
    })
    void authenticResponseStillMustMatchOrderAndCheckout(String field, String before, String after, String signature) throws Exception {
        var root = json.readTree(RESPONSE);
        var data = (ObjectNode) root.path("data");
        if (field.equals("amount") || field.equals("orderCode")) data.put(field, Long.parseLong(after));
        else data.put(field, after);
        ((ObjectNode) root).put("signature", signature);
        response = json.writeValueAsString(root);
        try (var client = new HttpPayOsClient(settings())) {
            assertThatThrownBy(() -> client.create(request())).isInstanceOfSatisfying(PayOsClientException.class,
                    error -> assertThat(error.reason()).isEqualTo(PayOsClientException.Reason.UNKNOWN_OUTCOME));
            assertThat(calls.get()).isEqualTo(1);
        }
    }

    @ParameterizedTest @ValueSource(strings = {"https://evil.example", "http://api-merchant.payos.vn", "https://api-merchant.payos.vn@evil.example", "https://api-merchant.payos.vn/proxy"})
    void refusesCredentialExfiltrationEndpoints(String endpoint) {
        var configured = settings();
        assertThatThrownBy(() -> new HttpPayOsClient(new PayOsSettings(true, URI.create(endpoint),
                configured.clientId(), configured.apiKey(), configured.checksumKey(), configured.timeout())))
                .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("test-api");
        assertThat(calls.get()).isZero();
    }

    @Test void rejectsOversizedAuthenticJsonRatherThanOnlyMalformedBodies() throws Exception {
        var root = (ObjectNode) json.readTree(RESPONSE);
        ((ObjectNode) root.path("data")).put("accountName", "x".repeat(70000));
        root.put("signature", "cad0e7215b99296b76b7bd97bc848470c859cf3c1b4cfa25bd2f11071c47eeeb");
        response = json.writeValueAsString(root);
        try (var client = new HttpPayOsClient(settings())) {
            assertThatThrownBy(() -> client.create(request())).isInstanceOfSatisfying(PayOsClientException.class,
                    error -> assertThat(error.reason()).isEqualTo(PayOsClientException.Reason.UNKNOWN_OUTCOME));
        }
    }

    @Test void deadlineCoversBodyEvenAfterHeadersArrive() {
        bodyGate = new CountDownLatch(1);
        headersSent = new CountDownLatch(1);
        var configured = settings();
        try (var client = new HttpPayOsClient(new PayOsSettings(true, configured.baseUrl(), configured.clientId(),
                configured.apiKey(), configured.checksumKey(), Duration.ofMillis(500)))) {
            long start = System.nanoTime();
            assertThatThrownBy(() -> client.create(request())).isInstanceOfSatisfying(PayOsClientException.class,
                    error -> assertThat(error.reason()).isEqualTo(PayOsClientException.Reason.UNKNOWN_OUTCOME));
            assertThat(headersSent.getCount()).isZero();
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
            assertThat(calls.get()).isEqualTo(1);
        }
    }

    @Test void capsInFlightCallsAndCloseCancelsWaitingRequests() throws Exception {
        bodyGate = new CountDownLatch(1);
        headersSent = new CountDownLatch(2);
        var configured = settings();
        ExecutorService callers = Executors.newFixedThreadPool(2);
        try (var client = new HttpPayOsClient(new PayOsSettings(true, configured.baseUrl(), configured.clientId(),
                configured.apiKey(), configured.checksumKey(), Duration.ofSeconds(10)))) {
            try {
                var first = callers.submit(() -> client.create(request()));
                var second = callers.submit(() -> client.create(request()));
                assertThat(headersSent.await(3, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> client.create(request())).isInstanceOfSatisfying(PayOsClientException.class,
                        error -> assertThat(error.reason()).isEqualTo(PayOsClientException.Reason.UNAVAILABLE));
                assertThat(calls.get()).isEqualTo(2);
                client.close();
                assertThatThrownBy(() -> first.get(2, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                        .hasCauseInstanceOf(PayOsClientException.class);
                assertThatThrownBy(() -> second.get(2, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                        .hasCauseInstanceOf(PayOsClientException.class);
            } finally {
                bodyGate.countDown();
                callers.shutdownNow();
                assertThat(callers.awaitTermination(3, TimeUnit.SECONDS)).isTrue();
            }
        }
    }

    @Test void releasesSlotAfterUncertainFailure() {
        try (var client = new HttpPayOsClient(settings())) {
            status = 503;
            for (int index = 0; index < 3; index++) {
                assertThatThrownBy(() -> client.create(request())).isInstanceOfSatisfying(PayOsClientException.class,
                        error -> assertThat(error.reason()).isEqualTo(PayOsClientException.Reason.UNKNOWN_OUTCOME));
            }
            status = 200;
            assertThat(client.create(request()).orderCode()).isEqualTo(123);
            assertThat(calls.get()).isEqualTo(4);
        }
    }
}
