package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import com.smartcattle.core_service.integration.ai.gemini.GeminiTransport;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GeminiTransportLifecycleTest {
    @Test
    void timeoutCancelsExchangeReleasesPermitAndKeepsUnknownEvidence() {
        HttpClient http = mock(HttpClient.class);
        CompletableFuture<HttpResponse<byte[]>> pending = new CompletableFuture<>();
        CompletableFuture<HttpResponse<byte[]>> completed = completedResponse();
        when(http.sendAsync(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any()))
                .thenReturn(pending, completed);
        try (GeminiTransport transport = transport(http, Duration.ofMillis(50), false)) {
            assertUnknown(catchThrowable(() -> transport.generate("{}", 32, body -> body)));
            assertThat(pending.isCancelled()).isTrue();
            assertThat(transport.<String>generate("{}", 32, body -> body)).isEqualTo("{}");
            verify(http, times(2)).sendAsync(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any());
        }
        verify(http, never()).shutdownNow();
    }

    @Test
    void interruptionCancelsExchangePreservesFlagAndReleasesPermit() throws Exception {
        HttpClient http = mock(HttpClient.class);
        CompletableFuture<HttpResponse<byte[]>> pending = new CompletableFuture<>();
        CountDownLatch dispatched = new CountDownLatch(1);
        when(http.sendAsync(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any())).thenAnswer(invocation -> {
            dispatched.countDown(); return pending;
        });
        try (GeminiTransport transport = transport(http, Duration.ofSeconds(3), false)) {
            AtomicReference<Throwable> failure = new AtomicReference<>();
            AtomicBoolean interrupted = new AtomicBoolean();
            Thread worker = Thread.ofPlatform().start(() -> {
                failure.set(catchThrowable(() -> transport.generate("{}", 32, body -> body)));
                interrupted.set(Thread.currentThread().isInterrupted());
            });
            try {
                assertThat(dispatched.await(2, TimeUnit.SECONDS)).isTrue();
                worker.interrupt(); worker.join(2000);
                assertThat(worker.isAlive()).isFalse();
                assertUnknown(failure.get());
                assertThat(interrupted.get()).isTrue();
                assertThat(pending.isCancelled()).isTrue();
                CompletableFuture<HttpResponse<byte[]>> completed = completedResponse();
                when(http.sendAsync(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any())).thenReturn(completed);
                assertThat(transport.<String>generate("{}", 32, body -> body)).isEqualTo("{}");
            } finally { worker.interrupt(); worker.join(2000); }
        }
    }

    @Test
    void closeCancelsActiveBodyRejectsNewDispatchAndClosesOwnedClientOnce() throws Exception {
        HttpClient http = mock(HttpClient.class);
        CompletableFuture<HttpResponse<byte[]>> pending = new CompletableFuture<>();
        CountDownLatch dispatched = new CountDownLatch(1);
        when(http.sendAsync(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any())).thenAnswer(invocation -> {
            dispatched.countDown(); return pending;
        });
        GeminiTransport transport = transport(http, Duration.ofSeconds(3), true);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread worker = Thread.ofPlatform().start(() -> failure.set(catchThrowable(
                () -> transport.generate("{}", 32, body -> body))));
        try {
            assertThat(dispatched.await(2, TimeUnit.SECONDS)).isTrue();
            transport.close(); transport.close();
            worker.join(2000);
            assertThat(worker.isAlive()).isFalse();
            assertUnknown(failure.get());
            assertThat(pending.isCancelled()).isTrue();
            assertThatThrownBy(() -> transport.generate("{}", 32, body -> body))
                    .isInstanceOfSatisfying(AiProviderFailure.class,
                            error -> assertThat(error.evidence()).isEqualTo(AiFailureEvidence.NO_DISPATCH));
            verify(http).shutdownNow();
            verify(http).sendAsync(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any());
        } finally { transport.close(); worker.interrupt(); worker.join(2000); }
    }

    @Test
    void borrowedClientRemainsOpenAfterTransportClose() {
        HttpClient http = mock(HttpClient.class);
        GeminiTransport transport = transport(http, Duration.ofSeconds(1), false);
        transport.close();
        verify(http, never()).shutdownNow();
        verify(http, never()).close();
    }

    @Test
    void synchronousClientExceptionCannotProveNoDispatch() {
        HttpClient http = mock(HttpClient.class);
        when(http.sendAsync(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any()))
                .thenThrow(new IllegalStateException("PRIVATE_REQUEST_DETAIL"));
        try (GeminiTransport transport = transport(http, Duration.ofSeconds(1), false)) {
            assertUnknown(catchThrowable(() -> transport.generate("{}", 32, body -> body)));
        }
    }

    private static GeminiTransport transport(HttpClient http, Duration timeout, boolean owns) {
        return new GeminiTransport(http, URI.create("http://127.0.0.1:1/generate"),
                "test-key", "test-model", timeout, 1, owns);
    }

    @SuppressWarnings("unchecked")
    private static CompletableFuture<HttpResponse<byte[]>> completedResponse() {
        HttpResponse<byte[]> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(new byte[] {'{', '}'});
        return CompletableFuture.completedFuture(response);
    }

    private static void assertUnknown(Throwable failure) {
        assertThat(failure).isInstanceOfSatisfying(AiProviderFailure.class, error -> {
            assertThat(error.evidence()).isEqualTo(AiFailureEvidence.UNKNOWN);
            assertThat(error.getCause()).isNull();
            assertThat(error.getSuppressed()).isEmpty();
            assertThat(error.getMessage()).doesNotContain("PRIVATE");
        });
    }
}
