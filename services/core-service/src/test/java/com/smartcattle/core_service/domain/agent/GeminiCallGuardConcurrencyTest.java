package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import com.smartcattle.core_service.integration.ai.gemini.GeminiCallGuard;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GeminiCallGuardConcurrencyTest {
    @Test
    void rejectsNinthCombinedCallBeforeDispatchWhileEightResponsesAreStillBeingRead() throws Exception {
        GeminiCallGuard guard = new GeminiCallGuard();
        CountDownLatch entered = new CountDownLatch(8);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger dispatched = new AtomicInteger();
        var workers = Executors.newFixedThreadPool(9);
        List<Future<?>> active = new ArrayList<>();
        try {
            for (int i = 0; i < 8; i++) {
                active.add(workers.submit(() -> guard.execute(() -> {
                    dispatched.incrementAndGet();
                    entered.countDown();
                    try {
                        assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(interrupted);
                    }
                    return "complete body";
                })));
            }
            assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
            Future<?> rejected = workers.submit(() -> assertThatThrownBy(() -> guard.execute(() -> {
                dispatched.incrementAndGet();
                return "must not dispatch";
            })).isInstanceOfSatisfying(AiProviderFailure.class,
                    failure -> assertThat(failure.evidence()).isEqualTo(AiFailureEvidence.NO_DISPATCH)));
            rejected.get(1, TimeUnit.SECONDS);
            assertThat(dispatched.get()).isEqualTo(8);
            release.countDown();
            for (Future<?> call : active) call.get(2, TimeUnit.SECONDS);
            assertThat(guard.execute(() -> "reused")).isEqualTo("reused");
        } finally {
            release.countDown();
            workers.shutdownNow();
            assertThat(workers.awaitTermination(3, TimeUnit.SECONDS)).isTrue();
        }
    }
}
