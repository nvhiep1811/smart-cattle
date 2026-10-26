package com.smartcattle.core_service.integration.ai.gemini;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GeminiBoundedBodyTest {
    @Test
    void acceptsExactlyTheLimitWithoutCancelling() {
        GeminiBoundedBody body = new GeminiBoundedBody(4, false);
        Probe subscription = new Probe();
        body.onSubscribe(subscription);
        body.onNext(List.of(ByteBuffer.wrap(new byte[]{1, 2})));
        body.onNext(List.of(ByteBuffer.wrap(new byte[]{3, 4})));
        body.onComplete();

        assertThat(body.getBody().toCompletableFuture().join()).containsExactly(1, 2, 3, 4);
        assertThat(subscription.cancelled.get()).isFalse();
        assertThat(subscription.requests.get()).isEqualTo(3);
    }

    @Test
    void cancelsTheStreamBeforeBufferingMoreThanTheLimit() {
        GeminiBoundedBody body = new GeminiBoundedBody(4, false);
        Probe subscription = new Probe();
        body.onSubscribe(subscription);
        body.onNext(List.of(ByteBuffer.wrap(new byte[]{1, 2, 3})));
        body.onNext(List.of(ByteBuffer.wrap(new byte[]{4, 5})));

        assertThat(subscription.cancelled.get()).isTrue();
        assertThatThrownBy(() -> body.getBody().toCompletableFuture().join())
                .hasRootCauseInstanceOf(GeminiBoundedBody.ResponseTooLarge.class);
    }

    @Test
    void rejectsDeclaredOversizeBeforeRequestingChunks() {
        GeminiBoundedBody body = new GeminiBoundedBody(4, true);
        Probe subscription = new Probe();
        body.onSubscribe(subscription);

        assertThat(subscription.cancelled.get()).isTrue();
        assertThat(subscription.requests.get()).isZero();
        assertThatThrownBy(() -> body.getBody().toCompletableFuture().join())
                .hasRootCauseInstanceOf(GeminiBoundedBody.ResponseTooLarge.class);
    }

    private static final class Probe implements Flow.Subscription {
        private final AtomicBoolean cancelled = new AtomicBoolean();
        private final AtomicLong requests = new AtomicLong();

        @Override public void request(long n) { requests.addAndGet(n); }
        @Override public void cancel() { cancelled.set(true); }
    }
}
