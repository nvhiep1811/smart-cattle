package com.smartcattle.core_service.testsupport.attachment;

import com.smartcattle.core_service.integration.attachment.AttachmentScanner;
import com.smartcattle.core_service.integration.attachment.AttachmentValidation;
import com.smartcattle.core_service.integration.attachment.AttachmentValidationMain;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;

/** Shared parser/scanner fixtures, never a dependency on an executable test. */
public final class AttachmentProcessingFixtures {
    private AttachmentProcessingFixtures() { }

    @TestConfiguration(proxyBeanMethods=false)
    public static class ProcessingConfig {
        @Bean @Primary FixtureScanner fixtureScanner() { return new FixtureScanner(); }
        @Bean @Primary FixtureValidation fixtureValidation() { return new FixtureValidation(); }
    }
    public static final class FixtureScanner implements AttachmentScanner {
        public final AtomicInteger calls=new AtomicInteger();
        public volatile Result result=Result.CLEAN;
        public volatile Runnable before=()->{};
        @Override public Result scan(Path file,long bytes) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(file).exists(); before.run(); calls.incrementAndGet(); return result;
        }
        public void reset() { calls.set(0); result=Result.CLEAN; before=()->{}; }
    }
    public static final class FixtureValidation implements AttachmentValidation {
        public volatile boolean unavailable;
        @Override public Result validate(Path file,String type,long bytes) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            if(unavailable) return Result.unavailable();
            String result=AttachmentValidationMain.evaluate(file,type,bytes);
            return result.startsWith("VALID\t") ? new Result(Outcome.VALID,type) : Result.rejected();
        }
    }
}
