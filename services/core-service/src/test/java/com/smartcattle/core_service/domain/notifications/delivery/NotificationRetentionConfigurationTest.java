package com.smartcattle.core_service.domain.notifications.delivery;

import com.smartcattle.core_service.config.properties.NotificationRetentionProperties;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Scheduler lifecycle/configuration only, no provider or database. */
class NotificationRetentionConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Properties.class, NotificationRetentionScheduler.class);
    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(NotificationRetentionProperties.class)
    static class Properties {
        @Bean NotificationRetentionService service() { return mock(NotificationRetentionService.class); }
        @Bean MeterRegistry meters() { return new SimpleMeterRegistry(); }
    }
    @Test void pausedRetentionAllocatesNoBackgroundScheduler() {
        runner.withPropertyValues("app.notifications.retention.scheduling-enabled=false")
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ThreadPoolTaskScheduler.class));
    }
    @Test void enabledRetentionUsesItsOwnSingleThreadAndClosesItWithContext() {
        var scheduler = new AtomicReference<ThreadPoolTaskScheduler>();
        runner.run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(ThreadPoolTaskScheduler.class);
            scheduler.set(context.getBean("notificationRetentionTaskScheduler", ThreadPoolTaskScheduler.class));
            assertThat(scheduler.get().getScheduledThreadPoolExecutor().getCorePoolSize()).isEqualTo(1);
        });
        assertThat(scheduler.get().getScheduledThreadPoolExecutor().isShutdown()).isTrue();
    }
    @Test void unboundedOrEmptyBatchCannotStartRetention() {
        runner.withPropertyValues("app.notifications.retention.batch-size=101").run(context -> assertThat(context).hasFailed());
        runner.withPropertyValues("app.notifications.retention.batch-size=0").run(context -> assertThat(context).hasFailed());
    }
}
