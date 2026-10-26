package com.smartcattle.core_service.domain.diagnosis.image;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DiagnosisDownloadScopeTest {
    @Test void watchdogAbortsBlockedReaderAndCloseWaitsForAbortExit() throws Exception {
        CountDownLatch entered=new CountDownLatch(1),aborting=new CountDownLatch(1),allowAbort=new CountDownLatch(1),unblocked=new CountDownLatch(1);
        InputStream stream=new InputStream() {
            public int read() throws IOException {
                entered.countDown();
                try { if(!unblocked.await(5,TimeUnit.SECONDS)) throw new IOException("fixture read blocked"); }
                catch(InterruptedException e) {throw new IOException(e);} return -1;
            }
            public void close() throws IOException {
                aborting.countDown();
                try { if(!allowAbort.await(5,TimeUnit.SECONDS)) throw new IOException("fixture abort blocked"); }
                catch(InterruptedException e) {throw new IOException(e);} unblocked.countDown();
            }
        };
        var scope=new DiagnosisDownloadScope(Duration.ofMillis(150));
        try(var executor=Executors.newVirtualThreadPerTaskExecutor()) {
            scope.attach(stream);
            var reader=executor.submit(() -> {return stream.read();});
            assertThat(entered.await(2,TimeUnit.SECONDS)).isTrue();
            assertThat(aborting.await(2,TimeUnit.SECONDS)).isTrue();
            var closer=executor.submit(() -> {scope.close();return true;});
            assertThat(closer.isDone()).isFalse();
            allowAbort.countDown();assertThat(reader.get(2,TimeUnit.SECONDS)).isEqualTo(-1);
            assertThat(closer.get(2,TimeUnit.SECONDS)).isTrue();
        } finally {allowAbort.countDown();scope.close();}
    }
    @Test void streamHandedOffAfterDeadlineIsClosedAndCannotBeRead() throws Exception {
        CountDownLatch expired=new CountDownLatch(1);
        var scope=new DiagnosisDownloadScope(Duration.ofMillis(50));
        try {
            scope.attach(new ByteArrayInputStream(new byte[]{1}) {public void close(){expired.countDown();}});
            assertThat(expired.await(2,TimeUnit.SECONDS)).isTrue();
            InputStream stream=new ByteArrayInputStream(new byte[]{1}) {public void close(){expired.countDown();}};
            assertThatThrownBy(() -> scope.attach(stream)).isInstanceOf(IOException.class);
            assertThat(expired.await(1,TimeUnit.SECONDS)).isTrue();
        } finally {scope.close();scope.close();}
    }
}
