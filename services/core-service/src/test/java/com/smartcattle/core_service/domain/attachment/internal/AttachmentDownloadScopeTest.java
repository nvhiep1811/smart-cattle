package com.smartcattle.core_service.domain.attachment.internal;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AttachmentDownloadScopeTest {
    @Test void lateHandoffClosesStreamExactlyOnce() throws Exception {
        var closed=new AtomicInteger();
        try(var scope=new AttachmentDownloadScope(Duration.ofMillis(10))) {
            long end=System.nanoTime()+Duration.ofSeconds(2).toNanos();
            boolean expired=false;
            while(!expired && System.nanoTime()<end) {
                try { scope.verify();Thread.sleep(5); }
                catch(IOException timeout) { expired=true; }
            }
            assertThat(expired).isTrue();
            assertThatThrownBy(()->scope.attach(new ByteArrayInputStream(new byte[0]) {
                @Override public void close() { closed.incrementAndGet(); }
            })).isInstanceOf(IOException.class);
        }
        assertThat(closed.get()).isEqualTo(1);
    }
    @Test void normalExitCancelsWatchdogAndClosesOnce() throws Exception {
        var closed=new AtomicInteger();
        var scope=new AttachmentDownloadScope(Duration.ofSeconds(30));
        scope.attach(new ByteArrayInputStream(new byte[]{1}) {
            @Override public void close() { closed.incrementAndGet(); }
        });
        scope.close();scope.close();
        assertThat(closed.get()).isEqualTo(1);
    }
    @Test void downloadDeadlineRejectsUnboundedConfiguration() {
        for(Duration timeout:new Duration[]{Duration.ZERO,Duration.ofMillis(-1),Duration.ofSeconds(121),null}) {
            assertThatThrownBy(()->new AttachmentDownloadService(null,null,null,timeout)).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
