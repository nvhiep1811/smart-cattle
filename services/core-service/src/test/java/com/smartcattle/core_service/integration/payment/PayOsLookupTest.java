package com.smartcattle.core_service.integration.payment;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PayOsLookupTest {
    // Independent HMAC fixture, using the SDK's sorted scalar/null + sorted-object array contract.
    private static final String RESPONSE = """
        {"code":"00","data":{"orderCode":123,"id":"abc123","amount":10000,
        "amountPaid":4000,"amountRemaining":6000,"status":"UNDERPAID",
        "createdAt":"2026-09-14T00:00:00Z","canceledAt":null,"cancellationReason":null,
        "transactions":[{"reference":"txn-1","transactionDateTime":"2026-09-14T01:00:00Z",
        "description":"SMARTCATT","amount":4000}]},
        "signature":"e07e3a024e5d373235c834e0f536064614d885be090c1b4b702c06b7ab18c942"}
        """;
    private static final String TWO_TRANSACTION_RESPONSE = """
        {"code":"00","data":{"orderCode":123,"id":"abc123","amount":10000,
        "amountPaid":4000,"amountRemaining":6000,"status":"UNDERPAID",
        "createdAt":"2026-09-14T00:00:00Z","canceledAt":null,"cancellationReason":null,
        "transactions":[{"reference":"txn-z","transactionDateTime":"2026-09-14T01:00:00Z",
        "description":"SMARTCATTLE","amount":2000},{"reference":"txn-a",
        "transactionDateTime":"2026-09-14T02:00:00Z","description":"SMARTCATTLE","amount":2000}]},
        "signature":"f74487f461ca07057df3da948a6d0f1ce2a228ed994cc55d53916e61f3528d53"}
        """;
    private HttpServer server;
    private String response = RESPONSE;
    private int status = 200;
    private ExecutorService serverExecutor;
    private CountDownLatch headersSent;
    private CountDownLatch bodyGate;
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
                    + exchange.getRequestBody().readAllBytes().length);
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.getResponseHeaders().set("Location", "/other");
            exchange.sendResponseHeaders(status, bytes.length);
            if (headersSent != null) headersSent.countDown();
            if (bodyGate != null) {
                try { bodyGate.await(10, TimeUnit.SECONDS); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            }
            try (var body = exchange.getResponseBody()) { body.write(bytes); }
            exchange.close();
        });
        server.start();
    }

    @AfterEach void stop() throws Exception {
        if (bodyGate != null) bodyGate.countDown();
        server.stop(0);
        serverExecutor.shutdownNow();
        assertThat(serverExecutor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
    }

    private PayOsSettings settings(boolean enabled) {
        return new PayOsSettings(enabled, URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                "test-client", "test-api", "test-checksum", Duration.ofSeconds(2));
    }

    @Test void observesSignedPartialPaymentThroughGetWithoutCreatingAnotherLink() {
        try (var client = new HttpPayOsClient(settings(true))) {
            assertThatCode(() -> assertThat(client.lookup(123, 10000))
                    .isEqualTo(new PayOsQueryClient.Observation(123, 10000, "abc123", "UNDERPAID", 4000, 6000, "txn-1",
                            List.of(new PayOsQueryClient.Transfer(4000, "txn-1", "2026-09-14T01:00:00Z")))))
                    .doesNotThrowAnyException();
        }
        assertThat(request.get()).isEqualTo("GET /v2/payment-requests/123 test-client test-api 0");
        assertThat(calls.get()).isEqualTo(1);
    }

    @ParameterizedTest @ValueSource(ints = {301, 307, 401, 404, 429, 500, 503})
    void httpFailureNeverBecomesNotFoundOrTriggersRetry(int httpStatus) {
        status = httpStatus;
        try (var client = new HttpPayOsClient(settings(true))) {
            assertUnknown(() -> client.lookup(123, 10000));
        }
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test void rejectsTamperedNestedTransaction() {
        response = RESPONSE.replace("txn-1", "txn-2");
        try (var client = new HttpPayOsClient(settings(true))) { assertUnknown(() -> client.lookup(123, 10000)); }
    }

    @Test void preservesTransactionArrayOrderDuringBodySignatureVerification() {
        response = TWO_TRANSACTION_RESPONSE;
        try (var client = new HttpPayOsClient(settings(true))) {
            assertThat(client.lookup(123, 10000).status()).isEqualTo("UNDERPAID");
        }
        response = TWO_TRANSACTION_RESPONSE.replace("txn-z", "txn-temp").replace("txn-a", "txn-z")
                .replace("txn-temp", "txn-a");
        try (var client = new HttpPayOsClient(settings(true))) { assertUnknown(() -> client.lookup(123, 10000)); }
    }

    @Test void splitPaidLinkNeverBorrowsTheFirstTransfersReference() throws Exception {
        response = paidFixture("[{\"amount\":4000,\"reference\":\"bank-A\"},{\"amount\":6000,\"reference\":\"bank-B\"}]");
        try (var client = new HttpPayOsClient(settings(true))) {
            var observed = client.lookup(123, 10000);
            assertThat(observed.amountPaid()).isEqualTo(10000);
            assertThat(observed.reference()).isNull();
        }
    }

    @Test void singleTransferMustActuallyProveTheAggregateBeforeRecovery() throws Exception {
        response = paidFixture("[{\"amount\":4000,\"reference\":\"bank-A\"}]");
        try (var client = new HttpPayOsClient(settings(true))) {
            assertThat(client.lookup(123, 10000).reference()).isNull();
        }
    }

    @Test void oneExactTransferRetainsItsVerifiedIdentity() throws Exception {
        response = paidFixture("[{\"amount\":10000,\"reference\":\"bank-A\"}]");
        try (var client = new HttpPayOsClient(settings(true))) {
            assertThat(client.lookup(123, 10000).reference()).isEqualTo("bank-A");
        }
    }

    private String paidFixture(String transactions) throws Exception {
        String canonical = "amount=10000&amountPaid=10000&amountRemaining=0&id=abc123&orderCode=123&status=PAID&transactions=" + transactions;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("test-checksum".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String signature = HexFormat.of().formatHex(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        return "{\"code\":\"00\",\"data\":{\"amount\":10000,\"amountPaid\":10000,\"amountRemaining\":0,"
                + "\"id\":\"abc123\",\"orderCode\":123,\"status\":\"PAID\",\"transactions\":" + transactions
                + "},\"signature\":\"" + signature + "\"}";
    }

    @Test void rejectsAuthenticResponseForWrongOrderOrAmount() {
        try (var client = new HttpPayOsClient(settings(true))) {
            assertUnknown(() -> client.lookup(124, 10000));
            assertUnknown(() -> client.lookup(123, 20000));
        }
    }

    @ParameterizedTest @ValueSource(strings = {"PENDING", "PROCESSING", "PAID", "CANCELLED", "EXPIRED", "FAILED"})
    void preservesProviderStatusAndAmountsWithoutInferringSettlement(String providerStatus) throws Exception {
        response = signedFixture(providerStatus, "4000");
        try (var client = new HttpPayOsClient(settings(true))) {
            var observation = client.lookup(123, 10000);
            assertThat(observation.status()).isEqualTo(providerStatus);
            assertThat(observation.amountPaid()).isEqualTo(4000);
            assertThat(observation.amountRemaining()).isEqualTo(6000);
        }
    }

    @ParameterizedTest @ValueSource(strings = {"-1", "9007199254740992", "\"4000\""})
    void rejectsAuthenticButInvalidPaidAmount(String paid) throws Exception {
        response = signedFixture("UNDERPAID", paid);
        try (var client = new HttpPayOsClient(settings(true))) { assertUnknown(() -> client.lookup(123, 10000)); }
    }

    @Test void unknownSignedStatusDoesNotDefaultToPending() throws Exception {
        response = signedFixture("NEW_PROVIDER_STATE", "4000");
        try (var client = new HttpPayOsClient(settings(true))) { assertUnknown(() -> client.lookup(123, 10000)); }
    }

    @Test void oversizedResponseReleasesSlotForNextLookup() {
        response = " ".repeat(65537) + RESPONSE;
        try (var client = new HttpPayOsClient(settings(true))) {
            assertUnknown(() -> client.lookup(123, 10000));
            response = RESPONSE;
            assertThat(client.lookup(123, 10000).status()).isEqualTo("UNDERPAID");
        }
    }

    @Test void deadlineCoversStalledResponseBody() throws Exception {
        headersSent = new CountDownLatch(1);
        bodyGate = new CountDownLatch(1);
        var base = settings(true);
        var bounded = new PayOsSettings(true, base.baseUrl(), base.clientId(), base.apiKey(), base.checksumKey(), Duration.ofMillis(500));
        try (var client = new HttpPayOsClient(bounded)) {
            long start = System.nanoTime();
            assertUnknown(() -> client.lookup(123, 10000));
            assertThat(headersSent.await(1, TimeUnit.SECONDS)).isTrue();
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
        }
    }

    @Test void closeCancelsTwoActiveLookupsAndThirdIsRejectedWithoutSending() throws Exception {
        headersSent = new CountDownLatch(2);
        bodyGate = new CountDownLatch(1);
        ExecutorService callers = Executors.newFixedThreadPool(2);
        try (var client = new HttpPayOsClient(settings(true))) {
            var first = callers.submit(() -> client.lookup(123, 10000));
            var second = callers.submit(() -> client.lookup(123, 10000));
            assertThat(headersSent.await(1, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> client.lookup(123, 10000)).isInstanceOfSatisfying(PayOsClientException.class,
                    error -> assertThat(error.reason()).isEqualTo(PayOsClientException.Reason.UNAVAILABLE));
            client.close();
            assertThatThrownBy(() -> first.get(1, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(PayOsClientException.class);
            assertThatThrownBy(() -> second.get(1, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(PayOsClientException.class);
            assertThat(calls.get()).isEqualTo(2);
        } finally {
            bodyGate.countDown();
            callers.shutdownNow();
            assertThat(callers.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    // Explicit canonical fixture, independent of the production sorting/parser implementation.
    private String signedFixture(String providerStatus, String paid) throws Exception {
        String canonical = "amount=10000&amountPaid=" + paid.replace("\"", "")
                + "&amountRemaining=6000&canceledAt=&cancellationReason=&createdAt=2026-09-14T00:00:00Z"
                + "&id=abc123&orderCode=123&status=" + providerStatus
                + "&transactions=[{\"amount\":4000,\"description\":\"SMARTCATT\",\"reference\":\"txn-1\","
                + "\"transactionDateTime\":\"2026-09-14T01:00:00Z\"}]";
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("test-checksum".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String signature = HexFormat.of().formatHex(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        return RESPONSE.replace("UNDERPAID", providerStatus).replace("\"amountPaid\":4000", "\"amountPaid\":" + paid)
                .replace("e07e3a024e5d373235c834e0f536064614d885be090c1b4b702c06b7ab18c942", signature);
    }

    @ParameterizedTest @ValueSource(strings = {"{}", "{\"code\":\"101\",\"desc\":\"not found\"}", "not-json"})
    void malformedOrBusinessFailureIsOnlyUnknown(String body) {
        response = body;
        try (var client = new HttpPayOsClient(settings(true))) { assertUnknown(() -> client.lookup(123, 10000)); }
    }

    @Test void disabledClosedInvalidAndTransactionalCallsNeverSend() {
        try (var disabled = new HttpPayOsClient(settings(false)); var client = new HttpPayOsClient(settings(true))) {
            assertThatThrownBy(() -> disabled.lookup(123, 10000)).isInstanceOf(PayOsClientException.class);
            assertThatThrownBy(() -> client.lookup(0, 10000)).isInstanceOf(PayOsClientException.class);
            assertThatThrownBy(() -> client.lookup(123, -1)).isInstanceOf(PayOsClientException.class);
            TransactionSynchronizationManager.setActualTransactionActive(true);
            try { assertThatThrownBy(() -> client.lookup(123, 10000)).isInstanceOf(IllegalStateException.class); }
            finally { TransactionSynchronizationManager.setActualTransactionActive(false); }
            client.close();
            assertThatThrownBy(() -> client.lookup(123, 10000)).isInstanceOf(PayOsClientException.class);
        }
        assertThat(calls.get()).isZero();
    }

    private void assertUnknown(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(PayOsClientException.class,
                error -> { assertThat(error.reason()).isEqualTo(PayOsClientException.Reason.UNKNOWN_OUTCOME);
                    assertThat(error.getCause()).isNull(); });
    }
}
