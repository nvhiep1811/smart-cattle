package com.smartcattle.core_service.integration.ai;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VisionInputGateContractTest {
    private static final String ACCEPTED = """
        {"status":"ACCEPTED","gateModelVersion":"gate-v1","gatePolicyVersion":"policy-v1"}
        """;
    private static final String NOT_CHECKED = """
        {"status":"NOT_CHECKED","gateModelVersion":null,"gatePolicyVersion":null}
        """;
    private final VisionResponseDecoder decoder = new VisionResponseDecoder();

    private static byte[] response(String input) {
        String data = """
            {"predicted_label":"LSD","confidence":90.0,"model_version":"fixture-v1",
             "disease_name":"LSD","description":"Preliminary","is_healthy":false,
             "processing_time_ms":12.0,"disclaimer":"Not clinical"
            """;
        if (input != null) data += ",\"inputAssessment\":" + input;
        return ("{\"code\":\"SUCCESS\",\"message\":\"ok\",\"data\":" + data + "}}").getBytes(StandardCharsets.UTF_8);
    }

    @Test void acceptedAndUncheckedAreDistinctAndLegacyStaysUnchecked() {
        assertThat(decoder.decode(response(ACCEPTED)).inputAssessment().status())
            .isEqualTo(VisionInputAssessment.Status.ACCEPTED);
        for (String field : new String[]{null, NOT_CHECKED}) {
            var result = decoder.decode(response(field));
            assertThat(result.inputAssessment().status()).isEqualTo(VisionInputAssessment.Status.NOT_CHECKED);
            assertThat(result.inputAssessment().gateModelVersion()).isNull();
        }
        assertThat(decoder.decode(response(ACCEPTED)).assessedFresh().inputAssessment().gatePolicyVersion())
            .isEqualTo("policy-v1");
    }

    @Test void malformedProofCannotDowngradeToUnchecked() {
        for (String bad : List.of("null", "{}", ACCEPTED.replace("gate-v1", ""),
                ACCEPTED.replace("\"gate-v1\"", "null"), ACCEPTED.replace("ACCEPTED", "NOT_CHECKED"),
                ACCEPTED.replace("\"status\":", "\"extra\":1,\"status\":"),
                ACCEPTED.replace("\"status\":", "\"status\":\"NOT_CHECKED\",\"status\":"))) {
            assertThatThrownBy(() -> decoder.decode(response(bad))).isInstanceOf(VisionClientException.class);
        }
    }

    @Test void requiredGateDoesNotAcceptOldOrOffService() throws Exception {
        try (var fixture = new Fixture()) {
            fixture.body.set(new String(response(null), StandardCharsets.UTF_8));
            try (var client = new HttpVisionClient(fixture.settings(true))) {
                assertThatThrownBy(() -> client.diagnose(new byte[]{1}, "image/png"))
                    .isInstanceOfSatisfying(VisionClientException.class,
                        failure -> assertThat(failure.evidence()).isEqualTo(AiFailureEvidence.UNKNOWN));
            }
            fixture.body.set(new String(response(ACCEPTED), StandardCharsets.UTF_8));
            try (var client = new HttpVisionClient(fixture.settings(true))) {
                assertThat(client.diagnose(new byte[]{1}, "image/png").inputAssessment().status())
                    .isEqualTo(VisionInputAssessment.Status.ACCEPTED);
            }
        }
    }

    @Test void verifiedSemanticRejectionDoesNotTripCircuitOrRetry() throws Exception {
        try (var fixture = new Fixture(); var client = new HttpVisionClient(fixture.settings(false))) {
            fixture.status = 422;
            fixture.body.set("{\"code\":\"IMAGE_OUT_OF_SCOPE\",\"message\":\"safe\",\"data\":null}");
            for (int i = 0; i < 6; i++) {
                assertThatThrownBy(() -> client.diagnose(new byte[]{1}, "image/png"))
                    .isInstanceOfSatisfying(VisionClientException.class, failure -> {
                        assertThat(failure.reason().name()).isEqualTo("IMAGE_OUT_OF_SCOPE");
                        assertThat(failure.evidence()).isEqualTo(AiFailureEvidence.COMPLETE_NO_RESULT);
                    });
            }
            fixture.status = 200;
            fixture.body.set(new String(response(ACCEPTED), StandardCharsets.UTF_8));
            assertThat(client.diagnose(new byte[]{1}, "image/png").inputAssessment().status())
                .isEqualTo(VisionInputAssessment.Status.ACCEPTED);
            assertThat(fixture.calls.get()).isEqualTo(7);
        }
    }

    @Test void uncertainInputIsAlsoVerifiedNoResultForAsyncPort() throws Exception {
        try (var fixture = new Fixture(); var client = new HttpVisionClient(fixture.settings(false))) {
            fixture.status = 422;
            fixture.body.set("{\"code\":\"IMAGE_SCOPE_UNCERTAIN\",\"message\":\"safe\",\"data\":null}");
            assertThatThrownBy(() -> client.diagnoseAsync(new byte[]{1}, "image/png").join())
                .cause().isInstanceOfSatisfying(VisionClientException.class, failure -> {
                    assertThat(failure.reason().name()).isEqualTo("IMAGE_SCOPE_UNCERTAIN");
                    assertThat(failure.evidence()).isEqualTo(AiFailureEvidence.COMPLETE_NO_RESULT);
                });
            assertThat(fixture.calls.get()).isEqualTo(1);
        }
    }

    @Test void malformedUnknownAndDuplicateRejectionsKeepUnknownEvidence() throws Exception {
        try (var fixture = new Fixture()) {
            fixture.status = 422;
            for (String bad : List.of("not JSON", "{\"code\":\"IMAGE_OUT_OF_SCOPE\"}",
                    "{\"code\":\"OTHER\",\"message\":\"safe\",\"data\":null}",
                    "{\"code\":\"IMAGE_OUT_OF_SCOPE\",\"code\":\"IMAGE_SCOPE_UNCERTAIN\",\"message\":\"safe\",\"data\":null}")) {
                fixture.body.set(bad);
                try (var client = new HttpVisionClient(fixture.settings(false))) {
                    assertThatThrownBy(() -> client.diagnose(new byte[]{1}, "image/png"))
                        .isInstanceOfSatisfying(VisionClientException.class,
                            failure -> assertThat(failure.evidence()).isEqualTo(AiFailureEvidence.UNKNOWN));
                }
            }
        }
    }

    @Test void malformedSuccessAndUnknown503AreNotProofOfNoResult() throws Exception {
        try (var fixture = new Fixture()) {
            for (int status : new int[]{200, 503}) {
                fixture.status = status;
                fixture.body.set("{\"code\":\"OTHER\"}");
                try (var client = new HttpVisionClient(fixture.settings(false))) {
                    assertThatThrownBy(() -> client.diagnose(new byte[]{1}, "image/png"))
                        .isInstanceOfSatisfying(VisionClientException.class,
                            failure -> assertThat(failure.evidence()).isEqualTo(AiFailureEvidence.UNKNOWN));
                }
            }
        }
    }

    private static final class Fixture implements AutoCloseable {
        final HttpServer server;
        final AtomicInteger calls = new AtomicInteger();
        final AtomicReference<String> body = new AtomicReference<>(new String(response(null), StandardCharsets.UTF_8));
        volatile int status = 200;

        Fixture() throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/api/v1/ai/diagnose", exchange -> {
                try {
                    calls.incrementAndGet();
                    exchange.getRequestBody().readAllBytes();
                    byte[] contents = body.get().getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(status, contents.length);
                    exchange.getResponseBody().write(contents);
                } finally { exchange.close(); }
            });
            server.start();
        }

        VisionProperties settings(boolean requireGate) {
            return new VisionProperties(true, URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                "fixture-token", Duration.ofMillis(100), Duration.ofSeconds(2), 1, 65536, requireGate);
        }

        @Override public void close() { server.stop(0); }
    }
}
