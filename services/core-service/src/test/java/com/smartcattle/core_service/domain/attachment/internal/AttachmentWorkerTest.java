package com.smartcattle.core_service.domain.attachment.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class AttachmentWorkerTest {

    @Test
    void wakeTriggersProcessingImmediatelyAndStopsCleanlyOnShutdown() throws Exception {
        AttachmentRecoveryService recovery = mock(AttachmentRecoveryService.class);
        AttachmentProcessingService processing = mock(AttachmentProcessingService.class);
        CountDownLatch ran = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        when(processing.runOnce()).thenAnswer(invocation -> {
            calls.incrementAndGet();
            ran.countDown();
            return 1;
        });

        AttachmentWorker worker = new AttachmentWorker(recovery, processing);
        try {
            worker.wake();
            assertThat(ran.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(calls.get()).isGreaterThanOrEqualTo(1);
        } finally {
            worker.shutdown();
        }

        int afterShutdown = calls.get();
        worker.wake();
        Thread.sleep(50);
        assertThat(calls.get()).isEqualTo(afterShutdown);
    }

    @Test
    void wakeSwallowsProcessingRuntimeFailureSoDurableJobsStayQueued() throws Exception {
        AttachmentRecoveryService recovery = mock(AttachmentRecoveryService.class);
        AttachmentProcessingService processing = mock(AttachmentProcessingService.class);
        CountDownLatch attempted = new CountDownLatch(1);
        when(processing.runOnce()).thenAnswer(invocation -> {
            attempted.countDown();
            throw new IllegalStateException("storage temporarily unavailable");
        });

        AttachmentWorker worker = new AttachmentWorker(recovery, processing);
        try {
            worker.wake();
            assertThat(attempted.await(2, TimeUnit.SECONDS)).isTrue();
        } finally {
            worker.shutdown();
        }
    }
}
