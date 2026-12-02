package com.smartcattle.core_service.integration.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Flow;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static com.smartcattle.core_service.integration.payment.PayOsClientException.Reason.DISABLED;
import static com.smartcattle.core_service.integration.payment.PayOsClientException.Reason.INVALID_INPUT;
import static com.smartcattle.core_service.integration.payment.PayOsClientException.Reason.UNAVAILABLE;
import static com.smartcattle.core_service.integration.payment.PayOsClientException.Reason.UNKNOWN_OUTCOME;

/** Bounded PayOS HTTP transport used only after explicit merchant configuration. */
public final class HttpPayOsClient implements PayOsClient, PayOsQueryClient, PayOsCancelClient, AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(HttpPayOsClient.class);
    private static final int BODY_LIMIT = 65536;
    private static final long MAX_SAFE_INTEGER = 9007199254740991L;
    private final PayOsSettings settings;
    private final HttpClient http;
    private final ObjectMapper json = new ObjectMapper();
    private final Semaphore slots = new Semaphore(2);
    private final Set<CompletableFuture<?>> pending = ConcurrentHashMap.newKeySet();
    private final Object lifecycle = new Object();
    private volatile boolean closed;

    public HttpPayOsClient(PayOsSettings settings) {
        if (settings == null || !validEndpoint(settings.baseUrl()) || settings.timeout() == null
                || settings.timeout().compareTo(Duration.ofMillis(50)) < 0
                || settings.timeout().compareTo(Duration.ofSeconds(30)) > 0
                || (settings.enabled() && (!credential(settings.clientId()) || !credential(settings.apiKey())
                || !credential(settings.checksumKey())))) {
            throw new IllegalArgumentException("Invalid payOS transport configuration");
        }
        this.settings = settings;
        http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(settings.timeout()).version(HttpClient.Version.HTTP_1_1).build();
    }

    @Override public PaymentLink create(CreateLink request) {
        if (closed) throw new PayOsClientException(UNAVAILABLE);
        if (!settings.enabled()) throw new PayOsClientException(DISABLED);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Persist dispatch intent and leave the transaction before calling payOS");
        }
        validate(request);
        if (!slots.tryAcquire()) throw new PayOsClientException(UNAVAILABLE);
        CompletableFuture<HttpResponse<byte[]>> future = null;
        try {
            Map<String, Object> payload = new TreeMap<>();
            payload.put("amount", request.amount());
            payload.put("cancelUrl", request.cancelUrl().toString());
            payload.put("description", request.description());
            payload.put("orderCode", request.orderCode());
            payload.put("returnUrl", request.returnUrl().toString());
            payload.put("signature", sign(canonical(payload)));
            payload.put("expiredAt", request.expiresAt().getEpochSecond());
            HttpRequest outbound = HttpRequest.newBuilder(settings.baseUrl().resolve("/v2/payment-requests"))
                    .timeout(settings.timeout()).header("x-client-id", settings.clientId()).header("x-api-key", settings.apiKey())
                    .header("Content-Type", "application/json").header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload))).build();
            synchronized (lifecycle) {
                if (closed) throw new PayOsClientException(UNAVAILABLE);
                future = http.sendAsync(outbound, ignored -> new LimitedBody());
                pending.add(future);
            }
            // Covers full body delivery, not just response headers. No application-level retry.
            HttpResponse<byte[]> response = future.get(settings.timeout().toMillis(), TimeUnit.MILLISECONDS);
            if (response.statusCode() != 200 || !response.headers().firstValue("Content-Type").orElse("")
                    .split(";", 2)[0].trim().equalsIgnoreCase("application/json")) {
                warnOutcome("create", request.orderCode(), "http_response", response.statusCode(), null);
                throw unknown();
            }
            return decode(response.body(), request);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            warnOutcome("create", request.orderCode(), "interrupted", null, null);
            throw unknown();
        } catch (PayOsClientException known) {
            throw known;
        } catch (TimeoutException timeout) {
            warnOutcome("create", request.orderCode(), "timeout", null, null);
            throw unknown();
        } catch (Exception failure) {
            // Do not leak provider bodies, credential headers, or signed URLs through exception chains.
            warnOutcome("create", request.orderCode(), "transport_error:" + failure.getClass().getSimpleName(), null, null);
            throw unknown();
        } finally {
            if (future != null) { future.cancel(true); pending.remove(future); }
            slots.release();
        }
    }

    @Override public Observation lookup(long orderCode, long expectedAmount) {
        if (closed) throw new PayOsClientException(UNAVAILABLE);
        if (!settings.enabled()) throw new PayOsClientException(DISABLED);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Leave the transaction before querying payOS");
        }
        if (orderCode <= 0 || orderCode > MAX_SAFE_INTEGER || expectedAmount <= 0 || expectedAmount > MAX_SAFE_INTEGER) {
            throw new PayOsClientException(INVALID_INPUT);
        }
        if (!slots.tryAcquire()) throw new PayOsClientException(UNAVAILABLE);
        CompletableFuture<HttpResponse<byte[]>> future = null;
        try {
            HttpRequest outbound = HttpRequest.newBuilder(settings.baseUrl().resolve("/v2/payment-requests/" + orderCode))
                    .timeout(settings.timeout()).header("x-client-id", settings.clientId()).header("x-api-key", settings.apiKey())
                    .header("Accept", "application/json").GET().build();
            synchronized (lifecycle) {
                if (closed) throw new PayOsClientException(UNAVAILABLE);
                future = http.sendAsync(outbound, ignored -> new LimitedBody());
                pending.add(future);
            }
            HttpResponse<byte[]> response = future.get(settings.timeout().toMillis(), TimeUnit.MILLISECONDS);
            if (response.statusCode() != 200 || !response.headers().firstValue("Content-Type").orElse("")
                    .split(";", 2)[0].trim().equalsIgnoreCase("application/json")) {
                warnOutcome("lookup", orderCode, "http_response", response.statusCode(), null);
                throw unknown();
            }
            return decodeObservation(response.body(), orderCode, expectedAmount);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            warnOutcome("lookup", orderCode, "interrupted", null, null);
            throw unknown();
        } catch (PayOsClientException known) {
            throw known;
        } catch (TimeoutException timeout) {
            warnOutcome("lookup", orderCode, "timeout", null, null);
            throw unknown();
        } catch (Exception failure) {
            warnOutcome("lookup", orderCode, "transport_error:" + failure.getClass().getSimpleName(), null, null);
            throw unknown();
        } finally {
            if (future != null) { future.cancel(true); pending.remove(future); }
            slots.release();
        }
    }

    /** Success only on HTTP 200 with code "00"; anything else is an unknown outcome for the lookup to settle. */
    @Override public void cancel(long orderCode, long expectedAmount) {
        if (closed) throw new PayOsClientException(UNAVAILABLE);
        if (!settings.enabled()) throw new PayOsClientException(DISABLED);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Leave the transaction before cancelling a payOS link");
        }
        if (orderCode <= 0 || orderCode > MAX_SAFE_INTEGER || expectedAmount <= 0 || expectedAmount > MAX_SAFE_INTEGER) {
            throw new PayOsClientException(INVALID_INPUT);
        }
        if (!slots.tryAcquire()) throw new PayOsClientException(UNAVAILABLE);
        CompletableFuture<HttpResponse<byte[]>> future = null;
        try {
            HttpRequest outbound = HttpRequest.newBuilder(settings.baseUrl().resolve("/v2/payment-requests/" + orderCode + "/cancel"))
                    .timeout(settings.timeout()).header("x-client-id", settings.clientId()).header("x-api-key", settings.apiKey())
                    .header("Content-Type", "application/json").header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("cancellationReason", "Owner cancelled"))))
                    .build();
            synchronized (lifecycle) {
                if (closed) throw new PayOsClientException(UNAVAILABLE);
                future = http.sendAsync(outbound, ignored -> new LimitedBody());
                pending.add(future);
            }
            HttpResponse<byte[]> response = future.get(settings.timeout().toMillis(), TimeUnit.MILLISECONDS);
            if (response.statusCode() != 200) {
                warnOutcome("cancel", orderCode, "http_response", response.statusCode(), null);
                throw unknown();
            }
            JsonNode root = json.readTree(response.body());
            if (root == null || !"00".equals(root.path("code").asText())) {
                warnOutcome("cancel", orderCode, "non_zero_code", response.statusCode(),
                        root == null ? null : root.path("code").asText());
                throw unknown();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            warnOutcome("cancel", orderCode, "interrupted", null, null);
            throw unknown();
        } catch (PayOsClientException known) {
            throw known;
        } catch (TimeoutException timeout) {
            warnOutcome("cancel", orderCode, "timeout", null, null);
            throw unknown();
        } catch (Exception failure) {
            warnOutcome("cancel", orderCode, "transport_error:" + failure.getClass().getSimpleName(), null, null);
            throw unknown();
        } finally {
            if (future != null) { future.cancel(true); pending.remove(future); }
            slots.release();
        }
    }

    private Observation decodeObservation(byte[] body, long orderCode, long expectedAmount) throws Exception {
        JsonNode root = json.readTree(body);
        if (root == null || !"00".equals(root.path("code").asText())) {
            warnOutcome("lookup", orderCode, "non_zero_code", 200, root == null ? null : root.path("code").asText());
            throw unknown();
        }
        JsonNode data = root.path("data");
        if (!data.isObject() || !data.path("transactions").isArray()) {
            warnOutcome("lookup", orderCode, "invalid_payload", 200, "00");
            throw unknown();
        }
        Map<String, Object> fields = new TreeMap<>();
        var names = data.fieldNames();
        while (names.hasNext()) {
            String name = names.next();
            JsonNode value = data.get(name);
            if (name.equals("transactions")) {
                List<Map<String, Object>> transactions = new ArrayList<>();
                for (JsonNode transaction : value) {
                    if (!transaction.isObject()) throw unknown();
                    Map<String, Object> sorted = new TreeMap<>();
                    var keys = transaction.fieldNames();
                    while (keys.hasNext()) {
                        String key = keys.next();
                        JsonNode scalar = transaction.get(key);
                        if (!(scalar.isNull() || scalar.isTextual() || scalar.isIntegralNumber() || scalar.isBoolean())) throw unknown();
                        // Preserve JSON scalar types/nulls inside the sorted transaction objects.
                        sorted.put(key, json.treeToValue(scalar, Object.class));
                    }
                    transactions.add(sorted);
                }
                fields.put(name, json.writeValueAsString(transactions));
            } else {
                if (!(value.isNull() || value.isTextual() || value.isIntegralNumber() || value.isBoolean())) throw unknown();
                fields.put(name, value.isNull() ? "" : value.asText());
            }
        }
        String signature = root.path("signature").asText();
        if (!signature.matches("[0-9a-fA-F]{64}") || !MessageDigest.isEqual(HexFormat.of().parseHex(signature),
                HexFormat.of().parseHex(sign(canonical(fields))))) {
            warnOutcome("lookup", orderCode, "signature_mismatch", 200, "00");
            throw unknown();
        }
        if (safeAmount(data, "orderCode") != orderCode || safeAmount(data, "amount") != expectedAmount) {
            warnOutcome("lookup", orderCode, "binding_mismatch", 200, "00");
            throw unknown();
        }
        String status = text(data, "status");
        if (!Set.of("PENDING", "CANCELLED", "UNDERPAID", "PAID", "EXPIRED", "PROCESSING", "FAILED").contains(status)) throw unknown();
        // No currency field in the GET model: bind to the persisted VND request amount upstream.
        // Observation is deliberately not a settlement decision, including PAID and partial cancellation.
        String reference = null;
        // A bank reference identifies one transfer, not the payment link's aggregate amount.
        // Split payments retain individual facts for operator reconciliation; never manufacture one full transfer.
        if (data.path("transactions").isArray() && data.path("transactions").size() == 1) {
            JsonNode first = data.path("transactions").get(0);
            JsonNode transactionReference = first.get("reference");
            JsonNode transactionAmount = first.get("amount");
            if (transactionReference != null && transactionReference.isTextual() && !transactionReference.textValue().isBlank()
                    && transactionAmount != null && transactionAmount.isIntegralNumber() && transactionAmount.canConvertToLong()
                    && transactionAmount.longValue() == safeAmount(data, "amountPaid")) {
                reference = transactionReference.textValue();
            }
        }
        List<Transfer> transfers = new ArrayList<>();
        // Parse only after authenticating the whole body, including the original transaction array order.
        // The existing response byte/deadline limits bound this list; do not truncate financial facts.
        for (JsonNode transaction : data.path("transactions")) {
            long amount = safeAmount(transaction, "amount");
            String transferReference = text(transaction, "reference");
            JsonNode rawTime = transaction.get("transactionDateTime");
            if (amount == 0 || transferReference.length() > 128
                    || (rawTime != null && !rawTime.isNull() && !rawTime.isTextual())) throw unknown();
            String time = rawTime == null || rawTime.isNull() ? null : rawTime.textValue();
            if (time != null && time.length() > 64) throw unknown();
            transfers.add(new Transfer(amount, transferReference, time));
        }
        return new Observation(orderCode, expectedAmount, text(data, "id"), status,
                safeAmount(data, "amountPaid"), safeAmount(data, "amountRemaining"), reference, transfers);
    }

    private long safeAmount(JsonNode data, String key) {
        JsonNode value = data.path(key);
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 0
                || value.longValue() > MAX_SAFE_INTEGER) throw unknown();
        return value.longValue();
    }

    private PaymentLink decode(byte[] body, CreateLink request) throws Exception {
        JsonNode root = json.readTree(body);
        if (root == null || !"00".equals(root.path("code").asText())) {
            warnOutcome("create", request.orderCode(), "non_zero_code", 200, root == null ? null : root.path("code").asText());
            throw unknown();
        }
        JsonNode data = root.path("data");
        if (!data.isObject()) {
            warnOutcome("create", request.orderCode(), "invalid_payload", 200, "00");
            throw unknown();
        }
        Map<String, Object> fields = new TreeMap<>();
        var names = data.fieldNames();
        while (names.hasNext()) {
            String key = names.next();
            JsonNode value = data.get(key);
            // Create-link response is scalar. Unknown nested structures require a reviewed contract update.
            if (!(value.isTextual() || value.isIntegralNumber() || value.isNull())) {
                warnOutcome("create", request.orderCode(), "non_scalar_field", 200, "00");
                throw unknown();
            }
            fields.put(key, value.isNull() ? "" : value.asText());
        }
        String signature = root.path("signature").asText();
        if (!signature.matches("[0-9a-fA-F]{64}") || !MessageDigest.isEqual(HexFormat.of().parseHex(signature),
                HexFormat.of().parseHex(sign(canonical(fields))))) {
            warnOutcome("create", request.orderCode(), "signature_mismatch", 200, "00");
            throw unknown();
        }
        if (!data.path("amount").isIntegralNumber() || !data.path("amount").canConvertToLong()
                || !data.path("orderCode").isIntegralNumber() || !data.path("orderCode").canConvertToLong()
                || data.path("amount").longValue() != request.amount() || data.path("orderCode").longValue() != request.orderCode()
                || !"VND".equals(data.path("currency").asText()) || !"PENDING".equals(data.path("status").asText())) {
            warnOutcome("create", request.orderCode(), "binding_mismatch", 200, "00");
            throw unknown();
        }
        String id = text(data, "paymentLinkId");
        URI checkout = URI.create(text(data, "checkoutUrl"));
        if (!secureUrl(checkout) || !"pay.payos.vn".equals(checkout.getHost())
                || !checkout.getPath().equals("/web/" + id) || checkout.getQuery() != null) {
            warnOutcome("create", request.orderCode(), "invalid_checkout_url", 200, "00");
            throw unknown();
        }
        return new PaymentLink(request.orderCode(), request.amount(), id, checkout, text(data, "qrCode"));
    }

    private String text(JsonNode data, String field) {
        JsonNode value = data.path(field);
        if (!value.isTextual() || value.textValue().isBlank()) throw unknown();
        return value.textValue();
    }

    private String sign(String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(settings.checksumKey().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
    }

    private String canonical(Map<String, Object> fields) {
        return fields.entrySet().stream().map(entry -> entry.getKey() + "=" + entry.getValue()).collect(Collectors.joining("&"));
    }

    private void validate(CreateLink request) {
        if (request == null || request.orderCode() <= 0 || request.orderCode() > MAX_SAFE_INTEGER
                || request.amount() <= 0 || request.amount() > MAX_SAFE_INTEGER || request.description() == null
                || !request.description().matches("[A-Za-z0-9 ]{1,25}") || request.description().isBlank()
                || !secureUrl(request.cancelUrl()) || !secureUrl(request.returnUrl()) || request.expiresAt() == null
                || !request.expiresAt().isAfter(Instant.now()) || request.expiresAt().getEpochSecond() > Integer.MAX_VALUE) {
            throw new PayOsClientException(INVALID_INPUT);
        }
    }

    private static boolean credential(String value) {
        return value != null && !value.isBlank() && value.length() <= 1024 && value.chars().allMatch(c -> c >= 33 && c <= 126);
    }

    private static boolean secureUrl(URI uri) {
        return uri != null && "https".equals(uri.getScheme()) && uri.getHost() != null
                && uri.getUserInfo() == null && uri.getFragment() == null && (uri.getPort() == -1 || uri.getPort() == 443);
    }

    private static boolean validEndpoint(URI uri) {
        if (uri == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || !("".equals(uri.getPath()) || "/".equals(uri.getPath()))) return false;
        return (secureUrl(uri) && "api-merchant.payos.vn".equals(uri.getHost()))
                || ("http".equals(uri.getScheme()) && "127.0.0.1".equals(uri.getHost()) && uri.getPort() > 0);
    }

    private static PayOsClientException unknown() { return new PayOsClientException(UNKNOWN_OUTCOME); }

    /** Logs closed diagnostic metadata only; never credentials, headers, bodies, URLs or bank references. */
    private static void warnOutcome(String op, long orderCode, String stage, Integer httpStatus, String payosCode) {
        String safeCode = payosCode == null || payosCode.isBlank()
                ? "none"
                : payosCode.matches("[A-Za-z0-9_-]{1,16}") ? payosCode : "invalid";
        log.warn("payOS {} unknown outcome: orderCode={}, stage={}, httpStatus={}, payosCode={}",
                op, orderCode, stage, httpStatus == null ? "none" : httpStatus, safeCode);
    }

    @Override public void close() {
        synchronized (lifecycle) {
            closed = true;
            pending.forEach(future -> future.cancel(true));
            http.shutdownNow();
        }
    }

    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private Flow.Subscription subscription;

        @Override public CompletionStage<byte[]> getBody() { return result; }
        @Override public void onSubscribe(Flow.Subscription subscription) { this.subscription = subscription; subscription.request(1); }
        @Override public void onNext(List<ByteBuffer> chunks) {
            if (result.isDone()) return;
            for (ByteBuffer chunk : chunks) {
                if (chunk.remaining() > BODY_LIMIT - bytes.size()) {
                    subscription.cancel(); result.completeExceptionally(unknown()); return;
                }
                byte[] value = new byte[chunk.remaining()]; chunk.get(value); bytes.writeBytes(value);
            }
            subscription.request(1);
        }
        @Override public void onError(Throwable failure) { result.completeExceptionally(failure); }
        @Override public void onComplete() { result.complete(bytes.toByteArray()); }
    }
}
