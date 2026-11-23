package com.smartcattle.core_service.integration.ai;

import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.assertj.core.api.Assertions.*;
import static com.smartcattle.core_service.integration.ai.VisionClientException.Reason.*;

class HttpVisionClientTest {
    static final String SUCCESS = """
        {"code":"SUCCESS","message":"ok","data":{"predicted_label":"LSD",
        "confidence":87.5,"model_version":"v1","disease_name":"LSD","description":"Label",
        "is_healthy":false,"processing_time_ms":10,"disclaimer":"Preliminary only"}}
        """;
    HttpServer server;
    ExecutorService serverThreads;
    AtomicInteger calls = new AtomicInteger();
    AtomicReference<String> payload = new AtomicReference<>();
    AtomicReference<String> token = new AtomicReference<>();
    volatile int status = 200;
    volatile String body = SUCCESS;
    volatile boolean chunked;
    volatile CountDownLatch entered;
    volatile CountDownLatch release;
    volatile boolean holdBody;

    @BeforeEach void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serverThreads = Executors.newFixedThreadPool(4);
        server.setExecutor(serverThreads);
        server.createContext("/api/v1/ai/diagnose", exchange -> {
            calls.incrementAndGet();
            payload.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            token.set(exchange.getRequestHeaders().getFirst("X-Service-Token"));
            var latch = release;
            try {
                if (entered != null) entered.countDown();
                if (!holdBody && latch != null) latch.await(5, TimeUnit.SECONDS);
                byte[] response = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.getResponseHeaders().set("Location", "/redirect-target");
                exchange.sendResponseHeaders(status, chunked ? 0 : response.length);
                if (holdBody && latch != null) latch.await(5, TimeUnit.SECONDS);
                exchange.getResponseBody().write(response);
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            finally { exchange.close(); }
        });
        server.createContext("/redirect-target", exchange -> {
            calls.incrementAndGet(); exchange.sendResponseHeaders(500, -1); exchange.close();
        });
        server.start();
    }

    @AfterEach void stopServer() {
        if (release != null) release.countDown();
        server.stop(0); serverThreads.shutdownNow();
    }

    // Response-mapping tests must not impose a 100 ms connection SLA on a loaded CI host.
    // The explicit request deadline still governs the controlled timeout tests.
    VisionProperties settings(boolean enabled, long millis, int limit) {
        return new VisionProperties(enabled, URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
            "test-only-token", Duration.ofMillis(Math.min(1_000, millis)), Duration.ofMillis(millis), 1, limit);
    }

    VisionProperties settings(boolean enabled, long millis, int limit, int maxConcurrentCalls) {
        return new VisionProperties(enabled, URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
            "test-only-token", Duration.ofMillis(Math.min(1_000, millis)), Duration.ofMillis(millis), maxConcurrentCalls, limit);
    }

    @Test void realMultipartSuccessUsesOnlyConfiguredTokenAndSingleFile() {
        try (var client = new HttpVisionClient(settings(true, 2000, 65536))) {
            var result = client.diagnose(new byte[]{1,2,3}, "image/png");
            assertThat(result.predictedLabel()).isEqualTo(VisionResult.Label.LSD);
            assertThat(token.get()).isEqualTo("test-only-token");
            assertThat(payload.get()).contains("name=\"file\"", "Content-Type: image/png")
                .doesNotContain("farm", "cattle", "image_url");
            assertThat(calls.get()).isEqualTo(1);
        }
    }

    @Test void disabledAndInvalidInputNeverReachServer() {
        try (var disabled = new HttpVisionClient(settings(false, 1000, 65536));
             var client = new HttpVisionClient(settings(true, 1000, 65536))) {
            failure(() -> disabled.diagnose(new byte[]{1}, "image/png"), NOT_CONFIGURED);
            failure(() -> client.diagnose(new byte[0], "image/png"), INVALID_INPUT);
            failure(() -> client.diagnose(new byte[]{1}, "text/plain"), INVALID_INPUT);
            failure(() -> client.diagnose(new byte[10485761], "image/png"), INVALID_INPUT);
            assertThat(calls.get()).isZero();
        }
    }

    @Test void upstreamFailuresAreSanitizedAndNeverRetried() {
        Object[][] cases = {{503,"MODEL_NOT_READY",MODEL_NOT_READY}, {503,"SERVICE_BUSY",BUSY},
            {503,"SERVICE_NOT_CONFIGURED",UPSTREAM_NOT_CONFIGURED}, {401,"secret",UPSTREAM_AUTH_FAILED},
            {422,"secret",INVALID_RESPONSE}, {500,"secret",UNAVAILABLE}, {302,"secret",INVALID_RESPONSE}};
        for (Object[] c : cases) {
            status = (int)c[0]; body = "{\"code\":\"" + c[1] + "\",\"message\":\"private secret\",\"data\":null}";
            int before = calls.get();
            try (var client = new HttpVisionClient(settings(true, 2000, 65536))) {
                failure(() -> client.diagnose(new byte[]{1}, "image/png"), (VisionClientException.Reason)c[2]);
            }
            assertThat(calls.get()).isEqualTo(before + 1);
        }
    }

    @Test void declaredAndChunkedOversizedBodiesAreRejectedAndExactLimitWorks() {
        int size = SUCCESS.getBytes(StandardCharsets.UTF_8).length;
        for (boolean streaming : new boolean[]{false,true}) {
            chunked = streaming;
            try (var small = new HttpVisionClient(settings(true, 2000, size-1));
                 var exact = new HttpVisionClient(settings(true, 2000, size))) {
                failure(() -> small.diagnose(new byte[]{1}, "image/png"), INVALID_RESPONSE);
                assertThat(exact.diagnose(new byte[]{1}, "image/png").modelVersion()).isEqualTo("v1");
            }
        }
    }

    @Test void timeoutCoversHeadersAndBodyAndCapacityRecovers() {
        for (boolean delayedBody : new boolean[]{false,true}) {
            holdBody = delayedBody; release = new CountDownLatch(1);
            int before = calls.get();
            try (var client = new HttpVisionClient(settings(true, 250, 65536))) {
                failure(() -> client.diagnose(new byte[]{1}, "image/png"), TIMEOUT);
                assertThat(calls.get()).as("timeout must exercise the held HTTP response, not fail during connect")
                    .isEqualTo(before + 1);
                release.countDown(); release = null;
                assertThat(client.diagnose(new byte[]{1}, "image/png").modelVersion()).isEqualTo("v1");
            }
        }
    }

    @Test void bulkheadRejectsWithoutNetworkAndClosePreventsNewCalls() throws Exception {
        entered = new CountDownLatch(1); release = new CountDownLatch(1);
        var client = new HttpVisionClient(settings(true, 3000, 65536));
        try (var pool = Executors.newSingleThreadExecutor()) {
            var first = pool.submit(() -> client.diagnose(new byte[]{1}, "image/png"));
            assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
            failure(() -> client.diagnose(new byte[]{1}, "image/png"), BUSY);
            assertThat(calls.get()).isEqualTo(1);
            release.countDown();
            assertThat(first.get(2,TimeUnit.SECONDS).modelVersion()).isEqualTo("v1");
        } finally { release.countDown(); client.close(); }
        failure(() -> client.diagnose(new byte[]{1}, "image/png"), UNAVAILABLE);
    }

    @Test void repeatedFailuresOpenCircuitWithoutAdditionalHttpRequests() {
        status = 500; body = "{}";
        try (var client = new HttpVisionClient(settings(true, 2000, 65536))) {
            for (int i=0;i<5;i++) failure(() -> client.diagnose(new byte[]{1}, "image/png"), UNAVAILABLE);
            failure(() -> client.diagnose(new byte[]{1}, "image/png"), CIRCUIT_OPEN);
            assertThat(calls.get()).isEqualTo(5);
        }
    }

    private static void failure(Runnable call, VisionClientException.Reason reason) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(VisionClientException.class, e -> {
            assertThat(e.reason()).isEqualTo(reason);
            assertThat(e.getMessage()).doesNotContain("private", "secret");
            assertThat(e.getCause()).isNull();
        });
    }

    @Test void invalidImageResponsesDoNotTripCircuit() {
        status = 422; body = "{\"code\":\"INVALID_REQUEST\",\"message\":\"Invalid request\",\"data\":null}";
        try (var client = new HttpVisionClient(settings(true, 2000, 65536))) {
            for (int i=0;i<12;i++) failure(() -> client.diagnose(new byte[]{1}, "image/png"), INVALID_INPUT);
            status = 200; body = SUCCESS;
            assertThat(client.diagnose(new byte[]{1}, "image/png").modelVersion()).isEqualTo("v1");
            assertThat(calls.get()).isEqualTo(13);
        }
    }

    @Test void circuitAllowsHalfOpenProbeAndClosesAfterSuccess() throws Exception {
        var config = CircuitBreakerConfig.custom()
            .slidingWindowSize(2).minimumNumberOfCalls(2).failureRateThreshold(50)
            .waitDurationInOpenState(Duration.ofMillis(200)).permittedNumberOfCallsInHalfOpenState(1).build();
        status = 500; body = "{}";
        try (var client = new HttpVisionClient(settings(true, 2000, 65536), config)) {
            for (int i=0;i<2;i++) failure(() -> client.diagnose(new byte[]{1}, "image/png"), UNAVAILABLE);
            failure(() -> client.diagnose(new byte[]{1}, "image/png"), CIRCUIT_OPEN);
            status = 200; body = SUCCESS;
            Thread.sleep(250);
            assertThat(client.diagnose(new byte[]{1}, "image/png").modelVersion()).isEqualTo("v1");
            assertThat(client.diagnose(new byte[]{1}, "image/png").modelVersion()).isEqualTo("v1");
            assertThat(calls.get()).isEqualTo(4);
        }
    }

    @Test void interruptionPreservesFlagAndReleasesCapacity() throws Exception {
        entered = new CountDownLatch(1); release = new CountDownLatch(1);
        AtomicBoolean interrupted = new AtomicBoolean();
        AtomicReference<Throwable> error = new AtomicReference<>();
        try (var client = new HttpVisionClient(settings(true, 3000, 65536))) {
            Thread worker = Thread.ofPlatform().start(() -> {
                try { client.diagnose(new byte[]{1}, "image/png"); }
                catch (Throwable e) { error.set(e); interrupted.set(Thread.currentThread().isInterrupted()); }
            });
            try {
                assertThat(entered.await(2,TimeUnit.SECONDS)).isTrue();
                worker.interrupt(); worker.join(2000);
                assertThat(worker.isAlive()).isFalse();
                assertThat(error.get()).isInstanceOf(VisionClientException.class);
                assertThat(interrupted.get()).isTrue();
                release.countDown(); release = null;
                assertThat(client.diagnose(new byte[]{1}, "image/png").modelVersion()).isEqualTo("v1");
            } finally {
                if (release != null) release.countDown();
                worker.interrupt(); worker.join(2000);
            }
        }
    }

    @Test void diagnoseAsyncCompletesNormallyOnSuccess() throws Exception {
        try (var client = new HttpVisionClient(settings(true, 3000, 65536))) {
            CompletableFuture<VisionResult> future = client.diagnoseAsync(new byte[]{1, 2, 3}, "image/png");
            VisionResult result = future.get(5, TimeUnit.SECONDS);
            assertThat(result.predictedLabel()).isEqualTo(VisionResult.Label.LSD);
            assertThat(result.diseaseName()).isEqualTo("LSD");
            assertThat(result.confidence()).isEqualTo(87.5);
            assertThat(result.modelVersion()).isEqualTo("v1");
        }
    }

    @Test void diagnoseAsyncCompletesExceptionallyOnInvalidInput() {
        try (var client = new HttpVisionClient(settings(true, 3000, 65536))) {
            CompletableFuture<VisionResult> future = client.diagnoseAsync(new byte[0], "image/png");
            assertThatThrownBy(() -> future.get(5, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(VisionClientException.class)
                .satisfies(e -> {
                    VisionClientException vce = (VisionClientException) e.getCause();
                    assertThat(vce.reason()).isEqualTo(INVALID_INPUT);
                });
        }
    }
    @Test void closeCompletesQueuedAsyncRequestsInsteadOfLeavingTheirFuturesPending() throws Exception {
        entered = new CountDownLatch(4);
        release = new CountDownLatch(1);
        var client = new HttpVisionClient(settings(true, 3000, 65536, 16));
        try {
            List<CompletableFuture<VisionResult>> futures = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                futures.add(client.diagnoseAsync(new byte[]{1, 2, 3}, "image/png"));
            }
            assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();

            client.close();

            for (CompletableFuture<VisionResult> future : futures) {
                assertThatThrownBy(() -> future.get(2, TimeUnit.SECONDS))
                    .isInstanceOfAny(ExecutionException.class, CancellationException.class);
            }
            release.countDown();
            assertThat(calls.get()).isEqualTo(4);
        } finally {
            release.countDown();
            client.close();
        }
    }

    @Test void diagnoseAsyncCompletionReleasesSlotBeforeCallerResumes() throws Exception {
        try (var client = new HttpVisionClient(settings(true, 3000, 65536, 1))) {
            for (int round = 0; round < 25; round++) {
                CountDownLatch roundEntered = new CountDownLatch(1);
                CountDownLatch roundRelease = new CountDownLatch(1);
                entered = roundEntered;
                release = roundRelease;

                CompletableFuture<VisionResult> first = client.diagnoseAsync(new byte[]{1, 2, 3}, "image/png");
                int baseDependents = first.getNumberOfDependents();
                assertThat(roundEntered.await(2, TimeUnit.SECONDS)).isTrue();

                Thread releaser = Thread.ofPlatform().start(() -> {
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
                    while (first.getNumberOfDependents() <= baseDependents && System.nanoTime() < deadline) {
                        Thread.onSpinWait();
                    }
                    roundRelease.countDown();
                });
                try {
                    assertThat(first.get(5, TimeUnit.SECONDS).modelVersion()).isEqualTo("v1");
                    // Immediate follow-up after caller resumes must see the bulkhead slot already released.
                    entered = null;
                    release = null;
                    CompletableFuture<VisionResult> second = client.diagnoseAsync(new byte[]{1, 2, 3}, "image/png");
                    assertThat(second.get(5, TimeUnit.SECONDS).modelVersion()).isEqualTo("v1");
                } finally {
                    roundRelease.countDown();
                    releaser.join(2000);
                }
            }
        }
    }

    @Test void diagnoseAsyncCancelWhileHttpInFlightKeepsBulkheadSlotUntilCallFinishes() throws Exception {
        entered = new CountDownLatch(1);
        release = new CountDownLatch(1);
        try (var client = new HttpVisionClient(settings(true, 3000, 65536, 1))) {
            CompletableFuture<VisionResult> first = client.diagnoseAsync(new byte[]{1, 2, 3}, "image/png");
            assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(first.cancel(true)).isTrue();

            CompletableFuture<VisionResult> whileInFlight = client.diagnoseAsync(new byte[]{1, 2, 3}, "image/png");
            assertThatThrownBy(() -> whileInFlight.get(2, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(VisionClientException.class)
                .satisfies(e -> {
                    VisionClientException vce = (VisionClientException) e.getCause();
                    assertThat(vce.reason()).isEqualTo(BUSY);
                    assertThat(vce.evidence()).isEqualTo(AiFailureEvidence.NO_DISPATCH);
                });
            assertThat(calls.get()).isEqualTo(1);

            entered = null;
            release.countDown();

            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (true) {
                try {
                    VisionResult recovered = client.diagnoseAsync(new byte[]{1, 2, 3}, "image/png").get(2, TimeUnit.SECONDS);
                    assertThat(recovered.modelVersion()).isEqualTo("v1");
                    break;
                } catch (ExecutionException e) {
                    if (e.getCause() instanceof VisionClientException vce && vce.reason() == BUSY
                        && System.nanoTime() < deadline) {
                        Thread.onSpinWait();
                        continue;
                    }
                    throw e;
                }
            }
            assertThat(calls.get()).isEqualTo(2);
        } finally {
            if (release != null) {
                release.countDown();
            }
        }
    }

    @Test void diagnoseAsyncCancellingQueuedTaskSkipsHttpAndReleasesBulkheadSlot() throws Exception {
        entered = new CountDownLatch(4);
        release = new CountDownLatch(1);
        try (var client = new HttpVisionClient(settings(true, 3000, 65536, 5))) {
            List<CompletableFuture<VisionResult>> initial = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                initial.add(client.diagnoseAsync(new byte[]{1, 2, 3}, "image/png"));
            }
            assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
            // Request 5 is queued on the 4-thread executor; cancelling it must skip HTTP and free its slot.
            assertThat(initial.get(4).cancel(false)).isTrue();

            release.countDown();
            for (int i = 0; i < 4; i++) {
                assertThat(initial.get(i).get(5, TimeUnit.SECONDS).modelVersion()).isEqualTo("v1");
            }
            assertThat(calls.get()).isEqualTo(4);

            // Confirm all 5 concurrent slots are available again without leaking the cancelled queued permit.
            entered = null;
            release = null;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (true) {
                CountDownLatch batchEntered = new CountDownLatch(4);
                CountDownLatch batchRelease = new CountDownLatch(1);
                entered = batchEntered;
                release = batchRelease;
                List<CompletableFuture<VisionResult>> batch = new ArrayList<>();
                for (int i = 0; i < 5; i++) {
                    batch.add(client.diagnoseAsync(new byte[]{1, 2, 3}, "image/png"));
                }
                batchRelease.countDown();
                try {
                    for (CompletableFuture<VisionResult> f : batch) {
                        assertThat(f.get(5, TimeUnit.SECONDS).modelVersion()).isEqualTo("v1");
                    }
                    break;
                } catch (ExecutionException e) {
                    if (e.getCause() instanceof VisionClientException vce && vce.reason() == BUSY
                        && System.nanoTime() < deadline) {
                        for (CompletableFuture<VisionResult> f : batch) {
                            f.handle((r, err) -> null).get(2, TimeUnit.SECONDS);
                        }
                        continue;
                    }
                    throw e;
                }
            }
        } finally {
            if (release != null) {
                release.countDown();
            }
        }
    }
}
