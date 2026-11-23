package com.smartcattle.core_service.domain.notifications.delivery;

import com.smartcattle.core_service.config.properties.NotificationEmailProperties;
import com.smartcattle.core_service.integration.email.EmailProperties;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import static org.assertj.core.api.Assertions.assertThat;

class NotificationEmailConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Properties.class, NotificationEmailConfiguration.class);
    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({NotificationEmailProperties.class, EmailProperties.class})
    static class Properties { }
    @Test void defaultOffAllocatesNoSchedulerOrProvider() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ThreadPoolTaskScheduler.class));
    }
    @Test void enabledWithoutValidPublicOriginFailsClosed() {
        runner.withPropertyValues("app.notifications.email.enabled=true").run(context -> assertThat(context).hasFailed());
    }
    @Test void enabledSchedulerIsBoundedAndClosesWithContext() {
        var scheduler = new AtomicReference<ThreadPoolTaskScheduler>();
        runner.withPropertyValues("app.notifications.email.enabled=true", "app.email.public-web-origin=https://smartcattle.test")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(ThreadPoolTaskScheduler.class);
                    scheduler.set(context.getBean("notificationEmailTaskScheduler", ThreadPoolTaskScheduler.class));
                    assertThat(scheduler.get().getScheduledThreadPoolExecutor().getCorePoolSize()).isEqualTo(1);
                });
        assertThat(scheduler.get().getScheduledThreadPoolExecutor().isShutdown()).isTrue();
    }
    @Test void invalidBatchBudgetCannotEnableTheWorker() {
        runner.withPropertyValues("app.notifications.email.enabled=true", "app.email.public-web-origin=https://smartcattle.test", "app.notifications.email.batch-size=101")
                .run(context -> assertThat(context).hasFailed());
    }
}
