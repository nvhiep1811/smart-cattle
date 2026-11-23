package com.smartcattle.core_service.integration.attachment;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentConcurrencyGuard;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class AttachmentConcurrencyIntegrationTest {
    @Autowired AttachmentConcurrencyGuard guard;
    @Autowired StringRedisTemplate redis;
    @Test void thirdActorUploadBlockedAcrossInstances() {
        UUID actor = UUID.randomUUID();
        try (var secondInstance = new AttachmentConcurrencyGuard(redis);
             var first = guard.acquireUpload(actor); var second = secondInstance.acquireUpload(actor)) {
            assertThatThrownBy(() -> guard.acquireUpload(actor)).isInstanceOf(AppException.class);
        }
        try (var reusable = guard.acquireUpload(actor)) { assertThat(reusable).isNotNull(); }
    }
    @Test void fifthInstanceUploadBlockedAndReleaseIsIdempotent() {
        var first = guard.acquireUpload(UUID.randomUUID()); var second = guard.acquireUpload(UUID.randomUUID());
        var third = guard.acquireUpload(UUID.randomUUID()); var fourth = guard.acquireUpload(UUID.randomUUID());
        try { assertThatThrownBy(() -> guard.acquireUpload(UUID.randomUUID())).isInstanceOf(AppException.class); }
        finally { first.close(); second.close(); third.close(); fourth.close(); first.close(); }
        try (var reusable = guard.acquireUpload(UUID.randomUUID())) { assertThat(reusable).isNotNull(); }
    }
    @Test void revokedRedisPermitFailsClosedBeforeIo() {
        UUID actor = UUID.randomUUID();
        try (var permit = guard.acquireUpload(actor)) {
            redis.delete("attachment:upload:" + actor);
            assertThatThrownBy(() -> guard.call(permit, () -> "must not execute", Duration.ofSeconds(2), () -> {}))
                    .isInstanceOf(AppException.class);
        }
    }
    @Test void timeoutDoesNotReleaseInstanceSlotUntilRealTaskStops() throws Exception {
        CountDownLatch entered = new CountDownLatch(1), finish = new CountDownLatch(1), exited = new CountDownLatch(1);
        var first = guard.acquireUpload(UUID.randomUUID()); var second = guard.acquireUpload(UUID.randomUUID());
        var third = guard.acquireUpload(UUID.randomUUID()); var fourth = guard.acquireUpload(UUID.randomUUID());
        var caller = Executors.newSingleThreadExecutor();
        try {
            var result = caller.submit(() -> guard.call(first, () -> {
                entered.countDown();
                try { while (!finish.await(100, TimeUnit.MILLISECONDS)) {} }
                catch (InterruptedException exception) {
                    // Simulate native/remote I/O ignoring interrupt. Must retain the slot, not pretend it stopped.
                    while (finish.getCount() > 0) { Thread.onSpinWait(); }
                } finally { exited.countDown(); }
                return "late";
            }, Duration.ofMillis(300), () -> {}));
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> result.get(5, TimeUnit.SECONDS)).hasCauseInstanceOf(AppException.class);
            first.close();
            assertThatThrownBy(() -> guard.acquireUpload(UUID.randomUUID())).isInstanceOf(AppException.class);
            finish.countDown(); assertThat(exited.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            finish.countDown(); first.close(); second.close(); third.close(); fourth.close();
            caller.shutdownNow(); assertThat(caller.awaitTermination(5,TimeUnit.SECONDS)).isTrue();
        }
    }
}
