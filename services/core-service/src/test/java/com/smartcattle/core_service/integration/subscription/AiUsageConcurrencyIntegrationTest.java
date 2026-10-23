package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.ai.AiUsageTestDatabase;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Accepted;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiCompletion;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiRequest;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Pending;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;

class AiUsageConcurrencyIntegrationTest extends AiUsageTestDatabase {
    @Test void lastUnitSharedAcrossOwnerAndWorkerConcurrentConnections() throws Exception {
        var results = race(() -> admitAs(request(owner, key())), () -> admitAs(request(worker, key())));
        assertThat(results.stream().filter(Accepted.class::isInstance).count()).isEqualTo(1);
        assertThat(results.stream().filter(value -> value instanceof String).toList()).containsExactly("AI_USAGE_LIMIT_EXCEEDED");
        assertThat(counter("reserved")).isEqualTo(1);
    }

    @Test void sameKeyConcurrentAdmissionReservesOnce() throws Exception {
        AiRequest request = request(owner, key());
        var results = race(() -> admitAs(request), () -> admitAs(request));
        assertThat(results.stream().filter(Accepted.class::isInstance).count()).isEqualTo(1);
        assertThat(results.stream().filter(Pending.class::isInstance).count()).isEqualTo(1);
        assertThat(counter("reserved")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_ai_operations WHERE farm_id=?", Long.class, farm)).isEqualTo(1);
    }

    @Test void dispatchRaceGrantsExactlyOneApplicationCall() throws Exception {
        var handle = ((Accepted) usage.admit(request(owner, key()))).handle();
        var results = race(() -> { login(owner); return usage.dispatch(handle); }, () -> { login(owner); return usage.dispatch(handle); });
        assertThat(results).containsExactlyInAnyOrder(true, false);
    }

    @Test void concurrentFailuresReleaseOnlyOneReservation() throws Exception {
        var handle = ((Accepted) usage.admit(request(owner, key()))).handle(); usage.dispatch(handle);
        race(() -> { usage.fail(handle, AiFailureEvidence.COMPLETE_NO_RESULT, ErrorCode.SERVICE_UNAVAILABLE); return true; },
                () -> { usage.fail(handle, AiFailureEvidence.COMPLETE_NO_RESULT, ErrorCode.SERVICE_UNAVAILABLE); return true; });
        assertThat(counter("reserved")).isZero(); assertThat(counter("used")).isZero();
        assertThat(state(handle)).isEqualTo("FAILED");
    }

    private Object admitAs(AiRequest request) {
        login(request.actorId());
        try { return usage.admit(request); }
        catch (AppException failure) { return failure.getErrorCode().name(); }
    }

    private List<Object> race(Callable<Object> first, Callable<Object> second) throws Exception {
        CountDownLatch ready = new CountDownLatch(2); CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            Callable<Object> a = simultaneous(first, ready, start);
            Callable<Object> b = simultaneous(second, ready, start);
            Future<Object> one = executor.submit(a); Future<Object> two = executor.submit(b);
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue(); start.countDown();
            return List.of(one.get(20, TimeUnit.SECONDS), two.get(20, TimeUnit.SECONDS));
        } finally { start.countDown(); }
    }

    private Callable<Object> simultaneous(Callable<Object> task, CountDownLatch ready, CountDownLatch start) {
        return () -> {
            ready.countDown();
            if (!start.await(10, TimeUnit.SECONDS)) throw new AssertionError("Race start timed out");
            try { return task.call(); } finally { SecurityContextHolder.clearContext(); }
        };
    }
}
